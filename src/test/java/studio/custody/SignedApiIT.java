package studio.custody;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.Message;
import studio.custody.vault.VaultReferences;
import static org.awaitility.Awaitility.await;
import java.net.http.*;
import java.nio.file.*;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real loopback HTTP, Nimbus JWT, request JWS and PostgreSQL. Only Vault is simulated. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "server.address=127.0.0.1",
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.bridge.enabled=true",
    "custody.reconcile.enabled=true","custody.reconcile.initial-delay-ms=600000",
    "spring.rabbitmq.host=127.0.0.1","spring.rabbitmq.port=35672",
    "spring.rabbitmq.username=test","spring.rabbitmq.password=${TEST_PASSWORD}",
    "spring.kafka.bootstrap-servers=127.0.0.1:39092","custody.bridge.queue=proxy.signed",
    "custody.bridge.topic=platform.all","custody.bridge.domains="+SignedApiIT.DOMAIN,
    "custody.security.issuer=https://issuer.invalid","custody.security.audience=custody",
    "custody.identity.registry=true","custody.signature.jws.enabled=true",
    "custody.signature.jws.audience=custody-api"})
@Import(SignedApiIT.Setup.class)
@ContextConfiguration(initializers=BrokerIT.Readiness.class)
class SignedApiIT {
    static final String DOMAIN="5581da65-eca7-49b8-9089-c54056a5c2bf";
    @Autowired AlertsMonitor monitor;
    @Autowired VaultReferences references;
    @Autowired RabbitTemplate rabbit;
    private static final String FIRM=UUID.randomUUID().toString();
    private static final List<String> ACTORS=List.of("maker","first","second","risk");
    private static final Map<String,KeyPair> KEYS=new HashMap<>();
    private static KeyPair issuer;

    @DynamicPropertySource static void signingKeys(DynamicPropertyRegistry properties) throws Exception {
        var generator=KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        issuer=generator.generateKeyPair();
        for(int i=0;i<ACTORS.size();i++){
            String actor=ACTORS.get(i);
            var pair=generator.generateKeyPair();
            KEYS.put(actor,pair);
            var file=Files.createTempFile("custody-it-", ".pem");
            file.toFile().deleteOnExit();
            Files.writeString(file,"-----BEGIN PUBLIC KEY-----\n"+
                Base64.getMimeEncoder(64,new byte[]{10}).encodeToString(pair.getPublic().getEncoded())+
                "\n-----END PUBLIC KEY-----\n");
            String prefix="custody.signature.jws.keys["+i+"].";
            properties.add(prefix+"kid",()->"kid-"+actor);
            properties.add(prefix+"firm",()->FIRM);
            properties.add(prefix+"actor",()->actor);
            properties.add(prefix+"pem",file::toString);
        }
    }

    @TestConfiguration static class Setup {
        @Bean org.springframework.amqp.core.Queue signedQueue(){return new org.springframework.amqp.core.Queue("proxy.signed");}
        @Bean ProxyTest.Provider provider(){return new ProxyTest.Provider();}
        @Bean JwtDecoder decoder(){
            return NimbusJwtDecoder.withPublicKey((RSAPublicKey)issuer.getPublic()).build();
        }
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired Ledger ledger;
    @Autowired Dispatcher dispatcher;
    @Autowired ProxyTest.Provider provider;
    private static String role(String actor){return actor.equals("maker") || actor.equals("risk")?actor:"checker";}

    private String token(String actor,String digest,Instant now) throws Exception {
        var claims=new JWTClaimsSet.Builder().issuer("https://issuer.invalid").audience("custody")
            .subject(actor).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(now))
            .expirationTime(Date.from(now.plusSeconds(180))).claim("firm",FIRM)
            .claim("person","person-"+actor).claim("role",role(actor));
        if(digest!=null){
            claims.claim("digest",Ledger.hash(json.writeValueAsString(List.of("custody-decision-v1",digest,"approve"))))
                .claim("mfa_at",now.getEpochSecond());
        }
        var jwt=new SignedJWT(new JWSHeader(JWSAlgorithm.RS256),claims.build());
        jwt.sign(new RSASSASigner(issuer.getPrivate()));
        return jwt.serialize();
    }

    private HttpRequest request(String actor,String path,String body,String digest,boolean wrongKey) throws Exception {
        return request(actor,path,body,digest,wrongKey,Ledger.hash(actor+path+body));
    }
    private HttpRequest request(String actor,String path,String body,String digest,boolean wrongKey,String key) throws Exception {
        Instant now=Instant.now().minusSeconds(1);
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path))
            .timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+token(actor,digest,now));
        if(body==null)return request.GET().build();
        var payload=json.createObjectNode().put("aud","custody-api").put("firm",FIRM).put("actor",actor)
            .put("iat",now.getEpochSecond()).put("exp",now.getEpochSecond()+50)
            .put("method","POST").put("rawPath",path).put("query","")
            .put("contentType","application/json").put("idempotencyKey",key).put("bodySha256",Ledger.hash(body));
        var header=new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("custody-request+jws"))
            .keyID("kid-"+actor).build();
        var jws=new JWSObject(header,new Payload(payload.toString()));
        jws.sign(new RSASSASigner(KEYS.get(wrongKey?"second":actor).getPrivate()));
        return request.header("Idempotency-Key",key).header("X-Signature",jws.serialize())
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private final Set<String> successfulOperations=new ConcurrentSkipListSet<>();

    private void assertContractCoverage() throws Exception {
        var paths=json.readTree(Files.readAllBytes(Path.of("openapi.json"))).path("paths");
        var expected=new TreeSet<String>();
        paths.fields().forEachRemaining(entry->entry.getValue().fieldNames().forEachRemaining(method->{
            if(Set.of("get","post","put","patch","delete","head","options","trace").contains(method))
                expected.add(method.toUpperCase(Locale.ROOT)+" "+entry.getKey());
        }));
        assertEquals(expected,successfulOperations);
    }

    private JsonNode send(HttpClient http,HttpRequest request,int status) throws Exception {
        var response=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(status,response.statusCode(),request.uri().getPath());
        if(status==200){
            var path=request.uri().getPath().replaceAll("/[0-9a-f]{32}(?=/|$)","/{id}");
            successfulOperations.add(request.method()+" "+path);
        }
        return json.readTree(response.body());
    }

    private void checkDailyClose(HttpClient http,String wallet,String daily,String transfer) throws Exception {
        var db=ledger.db;
        LocalDate day=LocalDate.now(ledger.clock.withZone(ZoneOffset.UTC)).minusDays(1);
        db.update("insert into book_scope values(?,?,100,1)",wallet,day);
        db.update("insert into book_close values(?,?,100,0,1,?)",wallet,day,Ledger.hash("book"));
        db.update("insert into provider_close values(?,?,99,1,?)",wallet,day,Ledger.hash("provider-99"));
        ledger.booksEnabled=true;
        try {
            var initial=request("risk",daily,"{}",null,false);
            var mismatch=send(http,initial,200);
            assertEquals("BALANCE_MISMATCH",mismatch.path("reason").asText());
            assertEquals("100",mismatch.path("expected_atomic").asText());
            assertEquals("99",mismatch.path("provider_atomic").asText());
            assertFalse(mismatch.path("current").asBoolean(true));
            assertEquals("BOOK_HOLD",send(http,request("maker","/v1/transfers",transfer,null,false),409).path("error").asText());
            assertEquals(0,db.queryForObject("select count(*) from operation where firm=? and kind='transfer'",Integer.class,FIRM));
            db.update("update provider_close set units=100,evidence_digest=? where wallet=?",Ledger.hash("provider-100"),wallet);
            assertEquals(mismatch,send(http,initial,200));
            // Whitespace changes the signed bytes and the fixture's derived idempotency key.
            var matched=send(http,request("risk",daily,"{ }",null,false),200);
            assertEquals("MATCH",matched.path("reason").asText());
            assertTrue(matched.path("current").asBoolean());
            assertEquals(wallet,matched.path("wallet").asText());
            assertEquals(day.toString(),matched.path("day").asText());
            assertEquals(matched,send(http,request("risk",daily,null,null,false),200));
        }finally{
            ledger.booksEnabled=false;
        }
    }

    @Test void signedColdTransfer() throws Exception {
        var db=ledger.db;
        db.update("insert into tenant(firm) values(?)",FIRM);
        db.update("insert into policy values(?,'bitcoin','cold',80,120,4,1)",FIRM);
        for(String actor:ACTORS)
            db.update("insert into platform_identity(firm,actor,person,role_name,active_until) values(?,?,?,?,?)",
                FIRM,actor,"person-"+actor,role(actor),ledger.now()+600);
        try(var http=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).build()){
            assertEquals("bitcoin",send(http,request("maker","/v1/networks",null,null,false),200).get(0).path("network").asText());
            String body="{\"network\":\"bitcoin\"}";
            assertEquals("INVALID_SIGNATURE",send(http,request("maker","/v1/wallets",body,null,true),401).path("error").asText());
            assertEquals(0,db.queryForObject("select count(*) from operation where firm=?",Integer.class,FIRM));
            var create=request("maker","/v1/wallets",body,null,false);
            var result=send(http,create,200);
            assertEquals(result,send(http,create,200));
            assertEquals(1,db.queryForObject("select count(*) from operation where firm=?",Integer.class,FIRM));
            String wallet=result.get("id").asText();
            dispatcher.process(ledger.get(FIRM,wallet,"wallet"));
            String walletPath="/v1/wallets/"+wallet;
            assertEquals("ACTIVE",send(http,request("maker",walletPath,null,null,false),200).path("state").asText());
            String daily=walletPath+"/reconciliation";
            send(http,request("maker",daily,null,null,false),403);
            assertFalse(send(http,request("risk",daily,null,null,false),200).path("enabled").asBoolean(true));
            assertEquals("BOOKS_DISABLED",send(http,request("risk",daily,"{}",null,false),409).path("error").asText());
            assertEquals("100",send(http,request("maker",walletPath+"/balance",null,null,false),200).path("available_atomic").asText());
            var transfer=json.createObjectNode().put("wallet",wallet).put("network","bitcoin")
                .put("destination","cold").put("amount_atomic","60").toString();
            checkDailyClose(http,wallet,daily,transfer);
            db.update("insert into risk_profile values(?,'bitcoin',1,5,3,5,3,9,false)",FIRM);
            ledger.booksEnabled=true;
            var order=send(http,request("maker","/v1/transfers",transfer,null,false),200);
            assertEquals("PENDING",order.get("state").asText());
            String id=order.get("id").asText(),digest=order.get("digest").asText();
            String path="/v1/transfers/"+id;
            var approval=json.createObjectNode().put("decision","approve").put("digest",digest).toString();
            for(String actor:List.of("first","second")){
                var accepted=send(http,request(actor,path+"/decisions",approval,digest,false),200);
                assertEquals(actor.equals("first")?"PENDING":"READY",accepted.get("state").asText());
            }
            assertThrows(IllegalStateException.class,()->dispatcher.process(ledger.get(FIRM,id,"transfer")));
            assertEquals("UNKNOWN",send(http,request("maker",path,null,null,false),200).get("state").asText());
            db.update("insert into vault_domain values(?,?)",DOMAIN,FIRM);
            UUID entity=UUID.randomUUID(),event=UUID.randomUUID();
            var op=ledger.get(FIRM,id,"transfer");
            assertThrows(IllegalArgumentException.class,()->references.bind(op.command(),UUID.randomUUID(),
                VaultReferences.Kind.TRANSFER,entity));
            for(int i=0;i<2;i++) references.bind(op.command(),UUID.fromString(DOMAIN),VaultReferences.Kind.TRANSFER,entity);
            var envelope=json.createObjectNode().put("domainId",DOMAIN).put("id",event.toString())
                .put("sequenceNumber",1).put("savedAt",Instant.now().toString());
            envelope.putObject("payload").put("type","TransferUpdated").put("id",entity.toString());
            assertTrue(db.queryForObject("select retry_at from operation where id=?",Long.class,id)>ledger.now());
            for(int i=0;i<2;i++) rabbit.send("","proxy.signed",new Message(json.writeValueAsBytes(envelope)));
            await().atMost(Duration.ofSeconds(20)).until(()->db.queryForObject(
                "select count(*) from bridge_outbox where domain_id=? and event_id=? and sent_ms is not null",
                Integer.class,DOMAIN,event.toString())==1);
            assertEquals(1,db.queryForObject("select count(*) from audit_event where firm=? and ref=? and action_code='STATUS_REQUESTED'",
                Integer.class,FIRM,id));
            assertTrue(db.queryForObject("select retry_at from operation where id=?",Long.class,id)<=ledger.now());
            assertEquals("UNKNOWN",ledger.get(FIRM,id,"transfer").state());
            assertEquals("39",send(http,request("maker",walletPath+"/balance",null,null,false),200).path("available_atomic").asText());
            String rec="/v1/reconciliations";
            assertEquals(id,send(http,request("risk",rec,null,null,false),200).get(0).path("id").asText());
            String proof=json.createObjectNode().put("digest",digest).toString();
            assertTrue(send(http,request("risk","/v1/freeze","{}",null,false),200).path("frozen").asBoolean());
            var reconcile=request("risk",rec+"/"+id,proof,null,false);
            var queued=send(http,reconcile,200);
            assertTrue(queued.path("queued").asBoolean());
            assertEquals(queued,send(http,reconcile,200));
            assertEquals("UNKNOWN",ledger.get(FIRM,id,"transfer").state());
            assertEquals(1,provider.submissions);
            dispatcher.process(ledger.get(FIRM,id,"transfer"));
            assertEquals("SETTLED",send(http,request("maker",path,null,null,false),200).get("state").asText());
            assertEquals(1,provider.submissions);
            provider.version=2;
            assertEquals("39",send(http,request("maker",walletPath+"/balance",null,null,false),200).path("available_atomic").asText());
            assertEquals("FROZEN",send(http,request("maker","/v1/wallets","{ \"network\":\"bitcoin\" }",null,false),409).path("error").asText());
            monitor.scan();
            var alerts=send(http,request("risk","/v1/alerts",null,null,false),200);
            assertFalse(alerts.isEmpty());
            assertTrue(alerts.findValuesAsText("code").contains("BOOK_BREAK"));
            var ack=send(http,request("risk","/v1/alerts/"+alerts.get(0).get("id").asText()+"/ack","{}",null,false),200);
            assertTrue(ack.get("acknowledged").asBoolean());
            assertTrue(ledger.lock(FIRM));
            String unfreeze="/v1/unfreeze-requests";
            var applied=send(http,request("risk",unfreeze,"{}",null,false),200);
            String item=unfreeze+"/"+applied.get("id").asText();
            String d=applied.get("digest").asText();
            String vote=json.createObjectNode().put("decision","approve").put("digest",d).toString();
            for(String actor:List.of("first","second")){
                var accepted=send(http,request(actor,item+"/decisions",vote,d,false),200);
                assertEquals(actor.equals("first")?"PENDING":"APPLIED",accepted.path("state").asText());
            }
            assertEquals("APPLIED",send(http,request("risk",item,null,null,false),200).get("state").asText());
            assertFalse(ledger.lock(FIRM));
            var audit=send(http,request("risk","/v1/events",null,null,false),200);
            assertTrue(audit.isArray() && audit.size()>0);
            for(var row:audit)assertEquals(FIRM,row.path("firm").asText());
            assertContractCoverage();
            if(System.getenv("CUSTODY_HTTP_ROUNDS")!=null)measureHttp(http,body);
        } finally {ledger.booksEnabled=false;}
    }

    private static final int CLIENTS=6, ORDERS=20;
    private record Timing(String operation,long nanos,long heapBytes){}
    private JsonNode timed(HttpClient http,String path,String body,String key,String type,List<Timing> samples) throws Exception {
        long start=System.nanoTime();
        var result=send(http,request("maker",path,body,null,false,key),200);
        long elapsed=System.nanoTime()-start;
        var runtime=Runtime.getRuntime();
        samples.add(new Timing(type,elapsed,runtime.totalMemory()-runtime.freeMemory()));
        return result;
    }
    private static double percentile(long[] sorted,int p){
        return sorted[(sorted.length*p+99)/100-1]/1e6;
    }
    private void measureHttp(HttpClient http,String body) throws Exception {
        int rounds=Integer.parseInt(System.getenv("CUSTODY_HTTP_ROUNDS"));
        int warmup=Integer.parseInt(System.getenv().getOrDefault("CUSTODY_HTTP_WARMUP","1"));
        assertTrue(rounds>=1 && rounds<=30 && warmup>=1 && warmup<=3,"rounds 1..30, warmup 1..3");
        try(var pool=Executors.newFixedThreadPool(CLIENTS)){
            for(int r=1-warmup;r<=rounds;r++)httpRound(pool,http,body,r);
        }
    }
    private void httpRound(ExecutorService pool,HttpClient http,String body,int round) throws Exception {
        String wallets="select id from operation where firm=? and kind='wallet'";
        Set<String> previous=new HashSet<>(ledger.db.queryForList(wallets,String.class,FIRM));
        int priorKeys=ledger.db.queryForObject("select count(*) from replay where firm=?",Integer.class,FIRM);
        var ids=ConcurrentHashMap.<String>newKeySet();
        var ready=new CountDownLatch(CLIENTS);
        var start=new CountDownLatch(1);
        var jobs=new ArrayList<Future<List<Timing>>>();
        for(int client=0;client<CLIENTS;client++){
            int index=client;
            jobs.add(pool.submit(()->{
                var samples=new ArrayList<Timing>();
                ready.countDown();
                assertTrue(start.await(10,TimeUnit.SECONDS));
                for(int n=0;n<ORDERS;n++){
                    String key="capacity-http-"+round+"-"+index+"-"+n;
                    var created=timed(http,"/v1/wallets",body,key,"create",samples);
                    String id=created.required("id").asText();
                    assertEquals("READY",created.required("state").asText());
                    assertTrue(ids.add(id));
                    assertEquals(created,timed(http,"/v1/wallets",body,key,"replay",samples));
                    assertEquals(created,timed(http,"/v1/wallets/"+id,null,key,"read",samples));
                }
                return samples;
            }));
        }
        assertTrue(ready.await(10,TimeUnit.SECONDS));
        long t0=System.nanoTime();
        start.countDown();
        var samples=new ArrayList<Timing>();
        for(var job:jobs)samples.addAll(job.get(60,TimeUnit.SECONDS));
        double seconds=(System.nanoTime()-t0)/1e9;
        assertEquals(CLIENTS*ORDERS,ids.size());
        assertEquals(3*ids.size(),samples.size());
        assertTrue(Collections.disjoint(previous,ids));
        previous.addAll(ids);
        assertEquals(previous,new HashSet<>(ledger.db.queryForList(wallets,String.class,FIRM)));
        assertEquals(priorKeys+ids.size(),ledger.db.queryForObject("select count(*) from replay where firm=?",Integer.class,FIRM));
        var csv=new StringBuilder("operation,nanos,heapBytes\n");
        for(var s:samples)csv.append(s.operation()).append(',').append(s.nanos()).append(',').append(s.heapBytes()).append('\n');
        Files.writeString(Path.of("target","signed-http-"+round+".csv"),csv.toString());
        double rate=samples.size()/seconds;
        double heap=samples.stream().mapToLong(Timing::heapBytes).max().orElseThrow()/1048576.0;
        var metrics=new StringBuilder();
        for(String type:List.of("all","create","replay","read")){
            long[] sorted=samples.stream().filter(s->type.equals("all")||s.operation().equals(type))
                .mapToLong(Timing::nanos).sorted().toArray();
            double p95=percentile(sorted,95),p99=percentile(sorted,99);
            metrics.append(String.format(Locale.ROOT," %s_p95_ms=%.2f %s_p99_ms=%.2f",type,p95,type,p99));
            if(round>0)assertTrue(p95<=500 && p99<=1000,metrics.toString());
        }
        if(round>0)assertTrue(rate>=20,"calls/s "+rate);
        System.out.printf(Locale.ROOT,"%s HTTP round=%d clients=%d calls=%d unique=%d errors=0 duplicates=0 calls_s=%.2f sampledHeapMiB=%.1f%s%n",
            round>0?"PASS":"WARMUP",round,CLIENTS,samples.size(),ids.size(),rate,heap,metrics);
    }
}
