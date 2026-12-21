package studio.custody.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.vault.VaultPort;
import static org.junit.jupiter.api.Assertions.*;
import static java.nio.file.StandardOpenOption.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Only ops/verify-ha.sh creates this isolated database and disposable login. */
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/ha_test",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.reconcile.enabled=false","custody.bridge.enabled=false"})
@Import(ReservationIT.Setup.class)
class HaDrill {
    private static final String FIRM="ha-fixture";
    private static final int STOPPED=42;
    @Autowired Ledger ledger;
    @Autowired Dispatcher worker;
    @Autowired ReservationIT.Provider provider;

    private Ledger.Op seed(){
        var maker=new Actor(FIRM,"maker","maker","owner");
        ledger.db.update("insert into tenant(firm) values(?)",FIRM);
        ledger.db.update("insert into policy values(?,'bitcoin','cold',100,1000,5,1)",FIRM);
        var body=ledger.json.createObjectNode().put("network","bitcoin");
        String wallet=ledger.write(maker,"wallet-ha-01","wallet",body,()->ledger.prepare(maker,body,false)).path("id").asText();
        worker.process(ledger.get(FIRM,wallet,"wallet"));
        ledger.db.update("insert into risk_profile values(?,'bitcoin',1,5,3,5,3,9,false)",FIRM);
        ledger.db.update("insert into book_scope values(?,?,100,1)",wallet,LocalDate.now(ledger.clock));
        ledger.booksEnabled=true;
        var request=body.deepCopy().put("wallet",wallet).put("amount_atomic","60").put("destination","cold");
        String id=ledger.write(maker,"transfer-ha-01","transfer",request,()->ledger.prepare(maker,request,true)).path("id").asText();
        String digest=ledger.get(FIRM,id,"transfer").digest();
        for(int i=1;i<=2;i++){
            var actor=new Actor(FIRM,"checker"+i,"checker","person"+i);
            var choice=ledger.json.createObjectNode().put("digest",digest).put("decision","approve");
            ledger.write(actor,"approve-ha-"+i,"decision/"+id,choice,()->()->ledger.decide(actor,id,digest,"approve"));
        }
        return ledger.get(FIRM,id,"transfer");
    }

    private static void await(Path file) throws InterruptedException {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(!Files.exists(file)){
            if(System.nanoTime()>end)fail("HA barrier timeout "+file.getFileName());
            Thread.sleep(20);
        }
    }

    static final class MockVault extends ReservationIT.Provider {
        final Path dir;
        MockVault(Path dir){this.dir=dir;}
        @Override public Result submit(Command c){
            try{
                // Keep every attempt, even if the same command is submitted twice.
                Files.writeString(dir.resolve("calls"),c.id()+"\n",CREATE,APPEND,SYNC);
                Files.writeString(dir.resolve("receipt"),c.id()+" "+c.digest(),CREATE_NEW,WRITE,SYNC);
            }catch(IOException e){throw new UncheckedIOException(e);}
            Runtime.getRuntime().halt(STOPPED); // child only, after effect, before response
            throw new AssertionError();
        }
        @Override public Result status(Command c){
            try{
                assertEquals(c.id()+" "+c.digest(),Files.readString(dir.resolve("receipt")));
                Files.writeString(dir.resolve("status"),c.id(),CREATE_NEW,WRITE,SYNC);
            }catch(IOException e){throw new UncheckedIOException(e);}
            return new Result(c,"SETTLED",2L);
        }
    }

    public static void main(String[] args) throws Exception {
        assertEquals("isolated-ha",System.getenv("HA_DRILL"));
        Path dir=Path.of(args[0]);
        String id=args[1],node=args[2];
        var ds=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:35432/ha_test?connectTimeout=4&socketTimeout=10",
            "ha_runtime",System.getenv("HA_PASSWORD"));
        var db=new JdbcTemplate(ds);
        assertEquals("ha_runtime",db.queryForObject("select current_user",String.class));
        new RuntimeBoundary(db).afterSingletonsInstantiated();
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var beans=new DefaultListableBeanFactory();
        beans.registerSingleton("vault",new MockVault(dir));
        beans.registerSingleton("auth",(DispatchAuthority)a->true);
        var clock=Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"),ZoneOffset.UTC);
        assertNull(System.getenv("HA_ATTEST"));
        var archive=new AuditArchive(db,tx,clock,retention(args[3]),dir.resolve("archive").toString());
        var l=new Ledger(db,tx,new ObjectMapper(),clock,beans.getBeanProvider(VaultPort.class),archive);
        l.booksEnabled=true;
        var dispatcher=new Dispatcher(l,beans.getBeanProvider(DispatchAuthority.class));
        dispatcher.boundary=new RuntimeBoundary(db);
        var op=l.get(FIRM,id,"transfer");
        assertEquals("READY",op.state());
        var missing=assertThrows(ResponseStatusException.class,()->dispatcher.process(op));
        assertEquals("RETENTION_UNVERIFIED",missing.getReason());
        Files.createFile(dir.resolve("ready-"+node));
        await(dir.resolve("start"));
        var stale=assertThrows(ResponseStatusException.class,()->dispatcher.process(op));
        assertEquals("STALE",stale.getReason());
        await(dir.resolve("recover"));
        assertEquals("UNKNOWN",l.get(FIRM,id,"transfer").state());
        dispatcher.reconcileEnabled=true;
        dispatcher.reconcile();
        assertFalse(Files.exists(dir.resolve("status")),"must respect retry time");
        var later=new Ledger(db,tx,l.json,Clock.offset(clock,Duration.ofSeconds(61)),l.ports,archive);
        later.booksEnabled=true;
        var retry=new Dispatcher(later,beans.getBeanProvider(DispatchAuthority.class));
        retry.boundary=new RuntimeBoundary(db);
        retry.reconcileEnabled=true;
        retry.reconcile();
        retry.reconcile();
        assertEquals("SETTLED",l.get(FIRM,id,"transfer").state());
    }

    private static MockEnvironment retention(String pin){
        return new MockEnvironment().withProperty("custody.audit.archive-id","ha-sandbox")
            .withProperty("custody.audit.verifier-keys",pin).withProperty("custody.audit.retention-days","365");
    }

    // The simulated archive authority has no permission to modify commands or receipts.
    private void attest(Path archive,java.security.KeyPair keys,Ledger.Op op,AuditArchive exporter) throws Exception {
        var ds=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:35432/ha_test",
            "ha_attestor",System.getenv("HA_ATTEST"));
        var db=new JdbcTemplate(ds);
        assertFalse(db.queryForObject("""
            select has_table_privilege(current_user,'operation','INSERT,UPDATE,DELETE')
              or has_table_privilege(current_user,'audit_receipt','INSERT,UPDATE,DELETE')
            """,Boolean.class));
        var seqs=ledger.db.queryForList("""
            select seq from audit_event where ref=? and action_code in ('CREATED','approve') order by seq
            """,Long.class,op.id());
        assertEquals(3,seqs.size());
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        int completed=0;
        for(long seq:seqs){
            String digest=Ledger.hash(Files.readString(archive.resolve(seq+".json")));
            assertEquals(digest,db.queryForObject("select digest from audit_receipt where seq=?",String.class,seq));
            String object="simulation-"+seq;
            long at=ledger.now(),until=at+366L*86400;
            var sign=java.security.Signature.getInstance("Ed25519");
            sign.initSign(keys.getPrivate());
            sign.update(RetentionVerifier.message("ha-sandbox",seq,digest,object,at,until));
            String sig=Base64.getUrlEncoder().withoutPadding().encodeToString(sign.sign());
            String kid=RetentionVerifier.id(keys.getPublic());
            tx.executeWithoutResult(t->{
                db.update("insert into retention_proof values(?,?,?,?,?)",seq,digest,object,at,until);
                db.update("insert into retention_signature values(?,?,?)",seq,kid,sig);
            });
            if(++completed<3){
                var missing=assertThrows(ResponseStatusException.class,()->exporter.requireArchived(op));
                assertEquals("RETENTION_UNVERIFIED",missing.getReason());
            }
        }
    }

    @Test void surviveLostWriter(@TempDir Path dir) throws Exception {
        assertEquals("isolated-ha",System.getenv("HA_DRILL"));
        String grants=Files.readString(Path.of("ops/runtime-grants.sql")).replace(":\"runtime_role\"","ha_runtime");
        new ResourceDatabasePopulator(new ByteArrayResource(grants.getBytes(UTF_8))).execute(ledger.db.getDataSource());
        var check=new RuntimeBoundary(new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:postgresql://127.0.0.1:35432/ha_test","ha_runtime",System.getenv("HA_PASSWORD"))));
        check.afterSingletonsInstantiated();
        // The only affected database is this isolated, disposable test cluster.
        for(var pair:List.of(
            List.of("alter table book_result disable trigger seal_day","alter table book_result enable trigger seal_day"),
            List.of("revoke select on retention_signature from ha_runtime","grant select on retention_signature to ha_runtime"),
            List.of("grant insert on retention_signature to ha_runtime","revoke insert on retention_signature from ha_runtime"),
            List.of("revoke select on retention_proof from ha_runtime","grant select on retention_proof to ha_runtime"),
            List.of("grant delete on book_result to ha_runtime","revoke delete on book_result from ha_runtime"))){
            ledger.db.execute(pair.getFirst());
            try {assertThrows(IllegalStateException.class,check::afterSingletonsInstantiated);}
            finally {ledger.db.execute(pair.getLast());}
            check.afterSingletonsInstantiated();
        }
        ledger.db.execute("grant select on audit_receipt to ha_attestor");
        ledger.db.execute("grant insert on retention_proof,retention_signature to ha_attestor");
        var op=seed();
        Path archive=Files.createDirectory(dir.resolve("archive"));
        var keys=java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String pin=Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
        var exporter=new AuditArchive(ledger.db,ledger.tx,ledger.clock,retention(pin),archive.toString());
        exporter.export();
        assertEquals("READY",op.state());
        List<Process> children=new ArrayList<>();
        try{
            for(String node:List.of("a","b")){
                var pb=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                    "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                    HaDrill.class.getName(),dir.toString(),op.id(),node,pin);
                pb.environment().remove("HA_ATTEST");
                pb.environment().remove("TEST_PASSWORD");
                children.add(pb.inheritIO().start());
            }
            await(dir.resolve("ready-a"));
            await(dir.resolve("ready-b"));
            assertFalse(Files.exists(dir.resolve("calls")));
            assertEquals("READY",ledger.get(FIRM,op.id(),"transfer").state());
            attest(archive,keys,op,exporter);
            exporter.requireArchived(op);
            Files.createFile(dir.resolve("start"));
            var dead=(Process)CompletableFuture.anyOf(children.get(0).onExit(),children.get(1).onExit()).get(30,TimeUnit.SECONDS);
            assertEquals(STOPPED,dead.exitValue());
            assertEquals("UNKNOWN",ledger.get(FIRM,op.id(),"transfer").state());
            assertEquals(List.of(op.id()),Files.readAllLines(dir.resolve("calls")));
            Files.createFile(dir.resolve("recover"));
            var survivor=children.get(0)==dead?children.get(1):children.get(0);
            assertTrue(survivor.waitFor(35,TimeUnit.SECONDS));
            assertEquals(0,survivor.exitValue());
            assertEquals(List.of(op.id()),Files.readAllLines(dir.resolve("calls")));
            assertEquals(op.id(),Files.readString(dir.resolve("status")));
            assertEquals("SETTLED",ledger.get(FIRM,op.id(),"transfer").state());
            for(String code:List.of("DISPATCH","SETTLED"))
                assertEquals(1,ledger.db.queryForObject("select count(*) from audit_event where ref=? and action_code=?",
                    Integer.class,op.id(),code));
            provider.confirmed.add(op.wallet());
            var remaining=ledger.tx.execute(s->{
                ledger.lock(FIRM);
                return ledger.available(ledger.get(FIRM,op.wallet(),"wallet"),
                    provider.balance(FIRM,op.wallet(),op.network()));
            });
            assertEquals(BigInteger.valueOf(39),remaining);
            Files.writeString(Path.of(System.getenv("HA_RESULT")),"PASS both workers blocked before independent attestation; 1/3 and 2/3 blocked, 3/3 signed retention proofs verified\nPASS two independent JVMs, one submit, abrupt exit after receipt, UNKNOWN to SETTLED by one status, 39 remaining\n",CREATE_NEW);
        }finally{
            for(Process child:children)if(child.isAlive())child.destroyForcibly().waitFor(5,TimeUnit.SECONDS);
        }
    }
}
