package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.vault.VaultPort;
import static org.junit.jupiter.api.Assertions.*;

/** Real PostgreSQL transactions, synthetic provider and identities. No network ledger calls. */
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.bridge.enabled=false"})
@Import(ReservationIT.Setup.class)
class ReservationIT {
    private static final Instant NOW=Instant.parse("2026-12-21T12:00:00Z");
    private static final String KEY="request-wallet-01";
    private record Wallet(Actor maker,String id,String network) {
        String firm(){return maker.firm();}
    }
    private static final class ReplyLost extends RuntimeException {}

    static class Provider implements VaultPort {
        final Map<String,AtomicInteger> attempts=new ConcurrentHashMap<>();
        final Map<String,Command> accepted=new ConcurrentHashMap<>();
        final Set<String> immediate=ConcurrentHashMap.newKeySet();
        final Set<String> rejected=ConcurrentHashMap.newKeySet();
        final Set<String> confirmed=ConcurrentHashMap.newKeySet();

        public Balance balance(String firm,String wallet,String network){
            boolean settled=confirmed.contains(wallet);
            return new Balance(firm,wallet,network,BigInteger.valueOf(settled?39:100),
                settled?2:1,NOW.getEpochSecond());
        }
        public Quote quote(String f,String w,String n,String alias,BigInteger amount){
            return new Quote(f,w,n,alias,amount,"test-address",1,BigInteger.ONE,NOW.getEpochSecond()+60);
        }
        public Result createWallet(Command c){return new Result(c,"ACTIVE",null);}
        public Result submit(Command c){
            attempts.computeIfAbsent(c.id(),id->new AtomicInteger()).incrementAndGet();
            accepted.putIfAbsent(c.id(),c);
            if(immediate.contains(c.id()))return new Result(c,"SETTLED",2L);
            throw new ReplyLost();
        }
        public Result status(Command c){
            assertEquals(accepted.get(c.id()),c);
            if(rejected.contains(c.id()))
                return new Result(c,"REJECTED",null,new FinalRejection(c.digest(),Ledger.hash("fixture-"+c.id()),1));
            return new Result(c,"SETTLED",2L);
        }
    }
    static class Roles implements DispatchAuthority {
        final Set<Actor> revoked=ConcurrentHashMap.newKeySet();
        public boolean active(Actor a){return !revoked.contains(a);}
    }
    @TestConfiguration static class Setup {
        @Bean @Primary Clock fixedClock(){return Clock.fixed(NOW,ZoneOffset.UTC);}
        @Bean Provider provider(){return new Provider();}
        @Bean Roles roles(){return new Roles();}
    }
    @Autowired Ledger ledger;
    @Autowired Dispatcher dispatcher;
    @Autowired Provider provider;
    @Autowired Roles roles;
    @Autowired ObjectProvider<DispatchAuthority> authority;

    private Wallet open(String network){
        String firm=UUID.randomUUID().toString();
        Actor maker=new Actor(firm,"maker","maker","owner");
        ledger.db.update("insert into tenant(firm) values(?)",firm);
        ledger.db.update("insert into policy values(?,?,'cold',100,10000,100,1)",firm,network);
        var body=ledger.json.createObjectNode().put("network",network);
        var created=ledger.write(maker,KEY,"wallet",body,()->ledger.prepare(maker,body,false));
        String id=created.get("id").asText();
        dispatcher.process(ledger.get(firm,id,"wallet"));
        assertEquals("ACTIVE",ledger.get(firm,id,"wallet").state());
        return new Wallet(maker,id,network);
    }
    private JsonNode request(Wallet w,String key,int amount){
        var body=ledger.json.createObjectNode().put("network",w.network()).put("wallet",w.id())
            .put("destination","cold").put("amount_atomic",Integer.toString(amount));
        return ledger.write(w.maker(),key,"transfer",body,()->ledger.prepare(w.maker(),body,true));
    }
    private Actor checker(Wallet w,String name){
        return new Actor(w.firm(),name,"checker",name);
    }
    private Ledger.Op ready(Wallet w){
        var initial=request(w,"transfer-key-01",60);
        String id=initial.get("id").asText(),digest=initial.get("digest").asText();
        for(String name:List.of("first","second")){
            Actor a=checker(w,name);
            var body=ledger.json.createObjectNode().put("digest",digest).put("decision","approve");
            ledger.write(a,"decision-key-"+name,"decision/"+id,body,()->()->ledger.decide(a,id,digest,"approve"));
        }
        var op=ledger.get(w.firm(),id,"transfer");
        assertEquals("READY",op.state());
        return op;
    }
    private BigInteger available(Wallet w){
        return ledger.tx.execute(tx->{
            ledger.lock(w.firm());
            return ledger.available(ledger.wallet(w.firm(),w.id(),w.network()),
                provider.balance(w.firm(),w.id(),w.network()));
        });
    }

    @Autowired studio.custody.vault.VaultReferences bindings;

    @Test void earlyEventAndFailedSubmitKeepImmediateStatusQuery(){
        var w=open("bitcoin");
        var op=ready(w);
        var domain=UUID.randomUUID();
        var entity=UUID.randomUUID();
        var event=UUID.randomUUID();
        ledger.db.update("insert into vault_domain(domain_id,firm) values(?,?)",domain.toString(),w.firm());
        ledger.db.update("insert into bridge_projection values(?,?,?,?,?,?)",
            domain.toString(),"RECONCILE_TRANSFER",entity.toString(),1L,event.toString(),false);
        var failure=assertThrows(ReplyLost.class,()->dispatcher.process(op));
        bindings.bind(op.command(),domain,studio.custody.vault.VaultReferences.Kind.TRANSFER,entity);
        dispatcher.defer(op,failure);
        assertEquals(ledger.now(),ledger.db.queryForObject("select retry_at from operation where id=?",Long.class,op.id()));
        assertEquals("UNKNOWN",ledger.get(w.firm(),op.id(),"transfer").state());
        assertEquals(BigInteger.valueOf(39),available(w));
        assertEquals(1,provider.attempts.get(op.id()).get());
    }

    @Test void verifiedNoExecutionReleasesOnlyItsReservation(){
        var w=open("bitcoin");
        var op=ready(w);
        request(w,"additional-transfer",20);
        assertThrows(ReplyLost.class,()->dispatcher.process(op));
        assertEquals(BigInteger.valueOf(18),available(w));
        provider.rejected.add(op.id());
        var pending=ledger.get(w.firm(),op.id(),"transfer");
        dispatcher.process(pending);
        dispatcher.process(pending);
        assertEquals(BigInteger.valueOf(79),available(w));
        assertEquals("REJECTED",ledger.get(w.firm(),op.id(),"transfer").state());
        assertEquals(1,provider.attempts.get(op.id()).get());
        assertEquals(1,ledger.db.queryForObject(
            "select count(*) from final_rejection where operation_id=?",Integer.class,op.id()));
    }

    @Test void sameActorAndKeysAcrossFirmsStaySeparate(){
        Wallet a=open("bitcoin"),b=open("bitcoin");
        assertNotEquals(a.id(),b.id());
        var first=request(a,"shared-transfer-key",60);
        var second=request(b,"shared-transfer-key",30);
        assertNotEquals(first.get("id"),second.get("id"));
        assertEquals(first,request(a,"shared-transfer-key",60));
        for(var w:List.of(a,b)){
            Wallet other=w==a?b:a;
            String foreign=(w==a?second:first).get("id").asText();
            assertEquals(404,assertThrows(ResponseStatusException.class,
                ()->ledger.get(w.firm(),other.id(),"wallet")).getStatusCode().value());
            assertEquals(404,assertThrows(ResponseStatusException.class,
                ()->ledger.get(w.firm(),foreign,"transfer")).getStatusCode().value());
        }
        assertEquals(BigInteger.valueOf(39),available(a));
        assertEquals(BigInteger.valueOf(69),available(b));
    }

    @Test void independentReservationsIncludeFeesAndNeverOverbook() throws Exception {
        Wallet w=open("bitcoin");
        int clients=8;
        var barrier=new CyclicBarrier(clients);
        try(var pool=Executors.newFixedThreadPool(clients)){
            List<Future<Boolean>> jobs=new ArrayList<>();
            for(int i=0;i<clients;i++){
                String key="parallel-transfer-"+i;
                jobs.add(pool.submit(()->{
                    barrier.await(10,TimeUnit.SECONDS);
                    try {
                        assertEquals("PENDING",request(w,key,50).get("state").asText());
                        return true;
                    } catch(ResponseStatusException denied){
                        assertEquals(409,denied.getStatusCode().value());
                        assertEquals("INSUFFICIENT",denied.getReason());
                        return false;
                    }
                }));
            }
            int success=0;
            for(var job:jobs) if(job.get(20,TimeUnit.SECONDS)) success++;
            assertEquals(1,success);
        }
        assertEquals(BigInteger.valueOf(49),available(w));
        assertEquals("PENDING",request(w,"remaining-transfer",48).get("state").asText());
        assertEquals(BigInteger.ZERO,available(w));
        assertEquals(100,ledger.db.queryForObject(
            "select sum(amount+fee) from operation where firm=? and kind='transfer'",Integer.class,w.firm()));
    }

    @ParameterizedTest @ValueSource(strings={"maker","second"})
    void revokedRolePreventsSubmission(String role){
        Wallet w=open("bitcoin");
        var op=ready(w);
        roles.revoked.add(role.equals("maker")?w.maker():checker(w,role));
        var denial=assertThrows(ResponseStatusException.class,()->dispatcher.process(op));
        assertEquals(403,denial.getStatusCode().value());
        assertFalse(provider.attempts.containsKey(op.id()));
        assertEquals(BigInteger.valueOf(39),available(w));
    }

    @ParameterizedTest @ValueSource(strings={"bitcoin","dogecoin","ethereum","avalanche-c","solana","litecoin","cardano"})
    void lostResponseReconcilesOnceFromCommittedState(String network){
        Wallet w=open(network);
        var op=ready(w);
        assertThrows(ReplyLost.class,()->dispatcher.process(op));
        assertEquals(BigInteger.valueOf(39),available(w));
        var fresh=new Dispatcher(ledger,authority);
        var pending=ledger.get(w.firm(),op.id(),"transfer");
        assertEquals("UNKNOWN",pending.state());
        fresh.process(pending);
        assertEquals(1,provider.attempts.get(op.id()).get());
        assertEquals("SETTLED",ledger.get(w.firm(),op.id(),"transfer").state());
        assertEquals("BALANCE_UNVERIFIED",assertThrows(ResponseStatusException.class,()->available(w)).getReason());
        provider.confirmed.add(w.id());
        assertEquals(BigInteger.valueOf(39),available(w));
    }

    @Test void dailyCloseBlocksBothStagesAndRequiresExactEvidence(){
        Wallet w=open("bitcoin");
        var op=ready(w);
        var books=new DailyBooks(ledger);
        var risk=new Actor(w.firm(),"risk","risk","risk");
        var db=ledger.db;
        var day=java.time.LocalDate.of(2026,12,20);
        var book=Ledger.hash("book");
        var providerProof=Ledger.hash("provider");
        ledger.booksEnabled=true;
        try {
            assertEquals("BOOK_HOLD",assertThrows(ResponseStatusException.class,()->dispatcher.process(op)).getReason());
            assertEquals("BOOK_HOLD",assertThrows(ResponseStatusException.class,()->request(w,"new-transfer-key",1)).getReason());
            assertEquals("SCOPE_REQUIRED",books.run(risk,w.id()).path("reason").asText());
            db.update("insert into book_scope values(?,?,100,1)",w.id(),day);
            assertThrows(org.springframework.dao.DataAccessException.class,()->db.update("""
                update book_result set reason='MATCH',actual=100,expected=100,provider_version=1,evidence=?
                where wallet=? and business_day=?
                """,Ledger.hash("fake-close"),w.id(),day));
            assertEquals("CLOSE_MISSING",books.run(risk,w.id()).path("reason").asText());
            db.update("insert into book_close values(?,?,100,0,1,?)",w.id(),day,book);
            db.update("insert into provider_close values(?,?,99,1,?)",w.id(),day,providerProof);
            assertEquals("BALANCE_MISMATCH",books.run(risk,w.id()).path("reason").asText());
            db.update("update provider_close set units=100 where wallet=?",w.id());
            assertTrue(books.run(risk,w.id()).path("current").asBoolean());
            assertEquals("ANOMALY_CONFIG",assertThrows(ResponseStatusException.class,()->dispatcher.process(op)).getReason());
            db.update("insert into risk_profile values(?,'bitcoin',1,5,3,5,3,9,false)",w.firm());
            assertEquals("ANOMALY_PROFILE_CHANGED",assertThrows(ResponseStatusException.class,()->dispatcher.process(op)).getReason());
            assertFalse(provider.attempts.containsKey(op.id()));
        } finally {ledger.booksEnabled=false;}
    }
    @Test void dailyCloseMatchesSettlementsFeesAndCredits(){
        Wallet w=open("bitcoin");
        var op=ready(w);
        assertThrows(ReplyLost.class,()->dispatcher.process(op));
        var db=ledger.db;
        var day=java.time.LocalDate.of(2026,12,21);
        var next=new Ledger(db,ledger.tx,ledger.json,Clock.fixed(NOW.plusSeconds(86400),ZoneOffset.UTC),ledger.ports,ledger.archive);
        next.booksEnabled=true;
        var books=new DailyBooks(next);
        var risk=new Actor(w.firm(),"risk","risk","risk");
        db.update("insert into book_scope values(?,?,100,1)",w.id(),day);
        db.update("insert into book_close values(?,?,42,3,2,?)",w.id(),day,Ledger.hash("book"));
        db.update("insert into provider_close values(?,?,42,2,?)",w.id(),day,Ledger.hash("provider"));
        assertEquals("UNRESOLVED",books.run(risk,w.id()).path("reason").asText());
        dispatcher.process(ledger.get(w.firm(),op.id(),"transfer"));
        assertEquals("DEBIT_MISMATCH",books.run(risk,w.id()).path("reason").asText());
        db.update("update book_close set provider_version=1,closing=100,credits=0 where wallet=?",w.id());
        db.update("update provider_close set provider_version=1,units=100 where wallet=?",w.id());
        assertEquals("STALE_CLOSE",books.run(risk,w.id()).path("reason").asText());
        db.update("update book_close set provider_version=2,closing=42,credits=3 where wallet=?",w.id());
        db.update("update provider_close set provider_version=2,units=42 where wallet=?",w.id());
        db.update("insert into book_debit values(?,?,?,?,60,2)",op.id(),w.id(),day,op.digest());
        assertEquals("DEBIT_MISMATCH",books.run(risk,w.id()).path("reason").asText());
        db.update("update book_debit set actual_fee=1 where operation_id=?",op.id());
        books.scan();
        assertEquals("MATCH",books.status(w.id()).path("reason").asText());
        assertThrows(ResponseStatusException.class,()->DailyBooks.verifyBalance(next,w.id(),1,BigInteger.valueOf(100)));
        assertThrows(ResponseStatusException.class,()->DailyBooks.verifyBalance(next,w.id(),2,BigInteger.valueOf(43)));
        assertThrows(org.springframework.dao.DataAccessException.class,()->
            db.update("update book_close set closing=10 where wallet=?",w.id()));
        var other=ready(open("bitcoin"));
        assertThrows(org.springframework.dao.DataAccessException.class,()->
            db.update("insert into book_debit values(?,?,?,?,60,1)",other.id(),w.id(),day,other.digest()));
        assertEquals("42",books.status(w.id()).path("expected_atomic").asText());
        assertEquals(1,db.queryForObject("select count(*) from audit_event where ref=? and action_code='BOOK_MATCH'",Integer.class,w.id()));
    }

    private JsonNode closeDay(Ledger at,Wallet w,String key){
        var actor=new Actor(w.firm(),"risk","risk","operator");
        return at.write(actor,key,"reconcile/books/"+w.id(),at.json.createObjectNode(),
            ()->()->new DailyBooks(at).run(actor,w.id()));
    }

    @ParameterizedTest(name="{0} approved transfer, mismatch, repair, idle close")
    @ValueSource(strings={"bitcoin","dogecoin","ethereum","avalanche-c","solana","litecoin","cardano"})
    void fullCycleWithRiskAndBooks(String network){
        Wallet w=open(network);
        var db=ledger.db;
        var day=NOW.atZone(ZoneOffset.UTC).toLocalDate();
        db.update("insert into risk_profile values(?,?,1,5,3,5,3,9,false)",w.firm(),network);
        db.update("insert into book_scope values(?,?,100,1)",w.id(),day);
        ledger.booksEnabled=true;
        try {
            var op=ready(w);
            assertNotEquals("default-v1",ledger.parse(op.payload()).path("riskProfile").asText("default-v1"));
            assertEquals(BigInteger.valueOf(39),available(w));
            provider.immediate.add(op.id());
            dispatcher.process(op);
            var done=ledger.get(w.firm(),op.id(),"transfer");
            assertEquals("SETTLED",done.state());
            dispatcher.process(done);
            assertEquals(1,provider.attempts.get(op.id()).get());
            provider.confirmed.add(w.id());
            assertEquals(BigInteger.valueOf(39),available(w));
            var later=new Ledger(db,ledger.tx,ledger.json,Clock.fixed(NOW.plusSeconds(172800),ZoneOffset.UTC),
                ledger.ports,ledger.archive);
            later.booksEnabled=true;
            db.update("insert into book_close values(?,?,39,0,2,?)",w.id(),day,Ledger.hash("book"+w.id()));
            db.update("insert into book_debit values(?,?,?,?,60,1)",op.id(),w.id(),day,op.digest());
            db.update("insert into provider_close values(?,?,38,2,?)",w.id(),day,Ledger.hash("wrong"+w.id()));
            var broken=closeDay(later,w,"close-mismatch-1");
            assertEquals("BALANCE_MISMATCH",broken.path("reason").asText());
            assertEquals("39",broken.path("expected_atomic").asText());
            assertEquals("38",broken.path("provider_atomic").asText());
            assertEquals("BOOK_HOLD",assertThrows(ResponseStatusException.class,()->DailyBooks.guard(later,w.id())).getReason());
            db.update("update provider_close set units=39,evidence_digest=? where wallet=?",Ledger.hash("fixed"+w.id()),w.id());
            assertEquals(broken.toString(),closeDay(later,w,"close-mismatch-1").toString());
            var fixed=closeDay(later,w,"close-repaired-2");
            assertEquals("MATCH",fixed.path("reason").asText());
            assertFalse(fixed.path("current").asBoolean(true));
            assertThrows(ResponseStatusException.class,()->DailyBooks.guard(later,w.id()));
            db.update("insert into book_close values(?,?,39,0,2,?)",w.id(),day.plusDays(1),Ledger.hash("idle"+w.id()));
            db.update("insert into provider_close values(?,?,39,2,?)",w.id(),day.plusDays(1),Ledger.hash("zero"+w.id()));
            assertTrue(closeDay(later,w,"close-idle-3").path("current").asBoolean());
            DailyBooks.guard(later,w.id());
            assertEquals(1,db.queryForObject("select count(*) from audit_event where ref=? and action_code='BOOK_BREAK'",
                Integer.class,w.id()));
            assertEquals(2,db.queryForObject("select count(*) from book_result where wallet=? and reason='MATCH'",
                Integer.class,w.id()));
        } finally {ledger.booksEnabled=false;}
    }

    @Test void checkerRefusalRestoresFundsWithoutSubmit(){
        var w=open("bitcoin");
        var order=request(w,"refusal-transfer",60);
        String id=order.path("id").asText(),digest=order.path("digest").asText();
        assertEquals(BigInteger.valueOf(39),available(w));
        var actor=checker(w,"first");
        var body=ledger.json.createObjectNode().put("digest",digest).put("decision","reject");
        var refusal=ledger.write(actor,"refusal-decision","decision/"+id,body,
            ()->()->ledger.decide(actor,id,digest,"reject"));
        assertEquals("REJECTED",refusal.path("state").asText());
        dispatcher.process(ledger.get(w.firm(),id,"transfer"));
        assertFalse(provider.attempts.containsKey(id));
        assertEquals(BigInteger.valueOf(100),available(w));
        assertEquals("STALE",assertThrows(ResponseStatusException.class,()->
            ledger.decide(checker(w,"second"),id,digest,"approve")).getReason());
    }

    @Test void dispatchParallelAcrossFirmsButOrderedWithinEach() {
        var a=open("bitcoin");
        var b=open("litecoin");
        var first=ready(a);
        var second=ready(b);
        var seen=new ConcurrentHashMap<String,List<String>>();
        var together=new CountDownLatch(2);
        var worker=new Dispatcher(ledger,authority){
            @Override void process(Ledger.Op op){
                var events=seen.computeIfAbsent(op.firm(),k->new CopyOnWriteArrayList<>());
                if(events.isEmpty()){
                    together.countDown();
                    try{assertTrue(together.await(5,TimeUnit.SECONDS));}
                    catch(InterruptedException e){throw new AssertionError(e);}
                }
                events.add(op.id());
            }
        };
        worker.parallelism=2;
        worker.handle(List.of(first,ledger.get(a.firm(),a.id(),"wallet"),second));
        assertEquals(List.of(first.id(),a.id()),seen.get(a.firm()));
        assertEquals(List.of(second.id()),seen.get(b.firm()));
        worker.parallelism=17;
        assertThrows(IllegalArgumentException.class,worker::validate);
    }
}
