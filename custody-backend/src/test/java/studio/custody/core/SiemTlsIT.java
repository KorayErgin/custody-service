package studio.custody.core;

import com.sun.net.httpserver.*;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.time.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:siemtls;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class SiemTlsIT {
    @TempDir Path dir;
    @Autowired Ledger ledger;
    private final String pass=UUID.randomUUID().toString();

    private void identity(String name) throws Exception {
        var tool=Path.of(System.getProperty("java.home"),"bin","keytool");
        var process=new ProcessBuilder(tool.toString(),"-genkeypair","-alias",name,"-keyalg","RSA",
            "-keysize","2048","-validity","1","-dname","CN="+name,"-ext","SAN=IP:127.0.0.1",
            "-keystore",dir.resolve(name).toString(),"-storetype","PKCS12","-storepass:env","TEST_PASS");
        process.environment().put("TEST_PASS",pass);
        assertEquals(0,process.start().waitFor());
    }

    private record Arrival(String peer,String method,String uri,List<String> keys,String body,boolean privateHeader) {}

    private Ledger at(long second){
        return new Ledger(ledger.db,ledger.tx,ledger.json,Clock.fixed(Instant.ofEpochSecond(second),ZoneOffset.UTC),
            ledger.ports,ledger.archive);
    }

    private void pending(String id,int attempt,long due,String reason){
        assertEquals(1,ledger.db.queryForObject("""
            select count(*) from siem_delivery where alert_id=? and attempts=? and retry_at=?
            and lease is null and delivered_at is null and last_error=?
            """,Integer.class,id,attempt,due,reason));
    }

    @Test void mutualTlsAndBoundReceipt() throws Exception {
        identity("server");
        identity("client");
        identity("untrusted");
        var serverKeys=KeyStore.getInstance(dir.resolve("server").toFile(),pass.toCharArray());
        var clientKeys=KeyStore.getInstance(dir.resolve("client").toFile(),pass.toCharArray());
        var trust=KeyStore.getInstance("PKCS12");
        trust.load(null,null);
        trust.setCertificateEntry("server",serverKeys.getCertificate("server"));
        try(var out=java.nio.file.Files.newOutputStream(dir.resolve("trust"))){trust.store(out,pass.toCharArray());}
        trust.deleteEntry("server");
        trust.setCertificateEntry("other",clientKeys.getCertificate("client"));
        try(var out=java.nio.file.Files.newOutputStream(dir.resolve("wrong-trust"))){trust.store(out,pass.toCharArray());}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(serverKeys,pass.toCharArray());
        var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(clientKeys);
        var tls=SSLContext.getInstance("TLS");
        tls.init(km.getKeyManagers(),tm.getTrustManagers(),null);
        var server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var received=new CopyOnWriteArrayList<Arrival>();
        server.setHttpsConfigurator(new HttpsConfigurator(tls){
            public void configure(HttpsParameters params){
                var ssl=tls.getDefaultSSLParameters();
                ssl.setNeedClientAuth(true);
                params.setSSLParameters(ssl);
            }
        });
        String id="c".repeat(32);
        server.createContext("/alerts",exchange->{
            try(exchange){
                var headers=exchange.getRequestHeaders();
                var body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                received.add(new Arrival(
                    ((HttpsExchange)exchange).getSSLSession().getPeerPrincipal().getName(),
                    exchange.getRequestMethod(),exchange.getRequestURI().toString(),
                    List.copyOf(headers.getOrDefault("Idempotency-Key",List.of())),body,
                    headers.containsKey("Authorization") || headers.containsKey("Cookie")
                        || headers.values().stream().flatMap(List::stream).anyMatch(v->v.contains("private-marker"))));
                exchange.getResponseHeaders().set("X-Alert-Id",received.size()==1?"b".repeat(32):id);
                exchange.sendResponseHeaders(204,-1);
            }
        });
        server.start();
        var env=new MockEnvironment()
            .withProperty("custody.siem.endpoint","https://127.0.0.1:"+server.getAddress().getPort()+"/alerts")
            .withProperty("custody.siem.key-store",dir.resolve("client").toString())
            .withProperty("custody.siem.trust-store",dir.resolve("trust").toString())
            .withProperty("custody.siem.key-store-password",pass).withProperty("custody.siem.trust-store-password",pass);
        var config=new SiemConfiguration();
        try{
            ledger.db.update("""
                insert into ops_alert(id,source_key,firm,ref,code,created)
                values(?,'private-marker-source','private-marker-firm','private-marker-ref','BOOK_BREAK',1)
                """,id);
            // Each dispatch uses a fresh worker. Only persisted state and the receiver survive.
            env.withProperty("custody.siem.trust-store",dir.resolve("wrong-trust").toString());
            try(var client=config.siemHttpClient(env)){
                assertTrue(config.siemDelivery(at(100),env,client).deliverOne());
                pending(id,1,105,"TRANSPORT");
                assertTrue(received.isEmpty());
            }

            env.withProperty("custody.siem.trust-store",dir.resolve("trust").toString())
                .withProperty("custody.siem.key-store",dir.resolve("untrusted").toString());
            try(var client=config.siemHttpClient(env)){
                assertTrue(config.siemDelivery(at(105),env,client).deliverOne());
                pending(id,2,115,"TRANSPORT");
                assertTrue(received.isEmpty());
            }

            env.withProperty("custody.siem.key-store",dir.resolve("client").toString());
            try(var client=config.siemHttpClient(env)){
                assertTrue(config.siemDelivery(at(115),env,client).deliverOne());
                pending(id,3,135,"NO_ACK");
                assertEquals(1,received.size());
                assertFalse(config.siemDelivery(at(134),env,client).deliverOne());
                assertTrue(config.siemDelivery(at(135),env,client).deliverOne());
                assertFalse(config.siemDelivery(at(999),env,client).deliverOne());
            }
            assertEquals(2,received.size());
            assertEquals(received.getFirst(),received.getLast());
            var sent=received.getFirst();
            assertEquals("CN=client",sent.peer());
            assertEquals("POST",sent.method());
            assertEquals("/alerts",sent.uri());
            assertEquals(List.of(id),sent.keys());
            assertFalse(sent.privateHeader());
            assertEquals(ledger.json.createObjectNode().put("id",id).put("code","BOOK_BREAK").put("created",1),
                ledger.json.readTree(sent.body()));
            assertEquals(1,ledger.db.queryForObject("""
                select count(*) from siem_delivery where alert_id=? and attempts=4 and delivered_at=135
                and last_error is null and lease is null
                """,Integer.class,id));
            assertNull(ledger.db.queryForObject("select acked_at from ops_alert where id=?",Long.class,id));
        }finally{server.stop(0);}
    }
}
