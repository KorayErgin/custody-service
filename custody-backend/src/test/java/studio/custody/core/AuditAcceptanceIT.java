package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.vault.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.nodes.required=true","custody.dispatch.enabled=false","custody.bridge.enabled=false"})
@Import(AuditAcceptanceIT.Setup.class)
class AuditAcceptanceIT {
    static class Provider extends ReservationIT.Provider implements AssetIntentPort {
        int submissions,queries;
        boolean wrong;
        public AssetIntentPort assetIntents(){return this;}
        public Receipt create(Command c){submissions++;throw new IllegalStateException("private-fixture");}
        public Receipt lookup(Command c){
            queries++;
            return new Receipt(c,wrong?new UUID(0,0):UUID.fromString(c.id().replaceFirst(
                "(.{8})(.{4})(.{4})(.{4})(.{12})","$1-$2-$3-$4-$5")),202);
        }
    }
    @TestConfiguration static class Setup {
        @Bean @Primary Clock clock18(){return Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"),ZoneOffset.UTC);}
        @Bean Provider provider(){return new Provider();}
        @Bean Authority roles(){return new Authority();}
    }
    static class Authority extends ReservationIT.Roles {
        volatile java.util.concurrent.CountDownLatch checked;
        public boolean active(Actor a){
            boolean ok=super.active(a);
            if(checked!=null && "two".equals(a.actor()))checked.countDown();
            return ok;
        }
    }
    @Autowired Authority roles;
    @Autowired BalanceQuery balances;
    @Autowired Ledger l;
    @Autowired Dispatcher dispatcher;
    @Autowired AssetIntentService api;
    @Autowired ProxyApi proxy;
    @Autowired Provider provider;
    @Autowired VaultReferences bindings;
    final String f=UUID.randomUUID().toString();
    final UUID domain=UUID.randomUUID();
    final Actor maker=new Actor(f,"maker","maker","person");
    @BeforeEach void setup(){
        provider.wrong=false;
        l.db.update("insert into tenant(firm) values(?)",f);
        l.db.update("insert into policy values(?,'bitcoin','safe',100,150,10,1)",f);
        l.db.update("insert into vault_domain values(?,?,'cold')",domain.toString(),f);
        l.db.update("insert into asset_control values(?,'bitcoin','cold','BTC',?,1,true,?)",f,domain.toString(),l.now());
        l.db.update("insert into node_snapshot values(?,'bitcoin',100,100,false,?,2,30)",f,l.now());
    }
    JsonNode remove(String key){
        return api.create(maker,key,l.json.createObjectNode().put("network","bitcoin")
            .put("mode","cold").put("asset","BTC").put("action","REMOVE"));
    }
    JsonNode wallet(){
        return (JsonNode)proxy.create(maker,"wallet-key",l.json.createObjectNode().put("network","bitcoin"));
    }
    void blocked(String reason,Runnable task){
        assertEquals(reason,assertThrows(ResponseStatusException.class,task::run).getReason());
    }
    Ledger.Op approve(){
        String id=remove("first").get("id").asText();
        var op=l.get(f,id,"asset");
        for(String name:List.of("one","two"))l.tx.executeWithoutResult(t->{
            l.lock(f);
            l.decide(new Actor(f,name,"checker",name),id,op.digest(),"approve","asset");
        });
        return l.get(f,id,"asset");
    }
    // Safety assertions. Only synthetic money, authorities and providers.
    @Test void resolutionMustRemainConsistentAcrossRevisions(){
        var op=approve();
        blocked("INTENT_UNKNOWN",()->dispatcher.process(op));
        dispatcher.process(l.get(f,op.id(),"asset"));
        assertEquals("ACCEPTED",l.get(f,op.id(),"asset").state());
        l.db.update("insert into asset_resolution values(?,2,true,?)",op.id(),Ledger.hash("applied removal"));
        l.db.update("update asset_control set revision=2 where firm=?",f);
        blocked("ASSET_CHANGE_PENDING",this::wallet);
        l.db.update("update asset_control set revision=3 where firm=?",f);
        assertThrows(ResponseStatusException.class,this::wallet,"Removal still conflicts with enabled asset at revision 3");
    }
    @Test void holdAtDispatchWhenCheckerWithdrawnDuringWait() throws Exception {
        var op=approve();
        int initial=provider.submissions;
        roles.checked=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()){
            var future=l.tx.execute(tx->{
                l.lock(f);
                var job=pool.submit(()->dispatcher.process(op));
                try{assertTrue(roles.checked.await(5,java.util.concurrent.TimeUnit.SECONDS));}
                catch(InterruptedException e){throw new IllegalStateException(e);}
                roles.revoked.add(new Actor(f,"two","checker","two"));
                return job;
            });
            try{future.get(10,java.util.concurrent.TimeUnit.SECONDS);}
            catch(java.util.concurrent.ExecutionException e){assertInstanceOf(ResponseStatusException.class,e.getCause());}
        }finally{roles.checked=null;}
        assertEquals(0,provider.submissions-initial,"External intent calls after withdrawal");
    }
    String activeWallet(){
        var id=wallet().path("id").asText();
        dispatcher.process(l.get(f,id,"wallet"));
        return id;
    }
    @Test void unresolvedDailyCloseShouldHoldRemoval(){
        var id=activeWallet();
        l.db.update("insert into book_scope values(?,?,0,1)",id,LocalDate.of(2026,12,20));
        l.booksEnabled=true;
        int before=provider.submissions;
        try{
            l.tx.executeWithoutResult(t->{
                l.lock(f);
                l.available(l.wallet(f,id,"bitcoin"),new VaultPort.Balance(f,id,"bitcoin",java.math.BigInteger.ZERO,2,l.now()));
            });
            blocked("BOOK_HOLD",()->DailyBooks.guard(l,id));
            try{dispatcher.process(approve());}
            catch(ResponseStatusException e){assertTrue(Set.of("BOOK_HOLD","ASSET_IN_USE","INTENT_UNKNOWN").contains(e.getReason()));}
            assertEquals(0,provider.submissions-before,"Removal intent calls with unresolved daily close");
        }finally{l.booksEnabled=false;}
    }
    @Test void inconsistentBalanceShouldInvalidateDashboard(){
        var id=activeWallet();
        var body=l.json.createObjectNode().put("network","bitcoin").put("wallet",id)
            .put("amount_atomic","59").put("destination","safe");
        proxy.transfer(maker,"reserve",body);
        provider.confirmed.add(id); // next version reports 39 while 60 is held
        blocked("RESERVATIONS_EXCEED_BALANCE",()->proxy.balance(maker,id));
        var summary=balances.balances(new Actor(f,"r","risk","risk")).getFirst();
        assertEquals("60",summary.reserved_atomic());
        assertNull(summary.available_atomic(),"Conflicting fresh observation should invalidate availability");
    }
    @Test void sameVersionShouldKeepLatestTimestamp(){
        var id=activeWallet();
        proxy.balance(maker,id);
        l.tx.executeWithoutResult(t->{
            l.lock(f);
            l.available(l.wallet(f,id,"bitcoin"),new VaultPort.Balance(f,id,"bitcoin",java.math.BigInteger.valueOf(100),1,l.now()-29));
        });
        assertEquals(l.now(),balances.balances(new Actor(f,"r","risk","risk")).getFirst().oldest_observed_at(),
            "Equal-version observation moved backwards");
    }
    @Test void transferMustRespectWithdrawnChecker() throws Exception {
        var id=activeWallet();
        var body=l.json.createObjectNode().put("network","bitcoin").put("wallet",id)
            .put("amount_atomic","59").put("destination","safe");
        String transferId=((JsonNode)proxy.transfer(maker,"withdrawn",body)).get("id").asText();
        var original=l.get(f,transferId,"transfer");
        for(String name:List.of("one","two"))l.tx.executeWithoutResult(t->{
            l.lock(f);
            l.decide(new Actor(f,name,"checker",name),transferId,original.digest(),"approve");
        });
        var ready=l.get(f,transferId,"transfer");
        assertEquals("READY",ready.state());
        roles.checked=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()){
            var future=l.tx.execute(tx->{
                l.lock(f);
                var job=pool.submit(()->dispatcher.process(ready));
                try{assertTrue(roles.checked.await(5,java.util.concurrent.TimeUnit.SECONDS));}
                catch(InterruptedException e){throw new IllegalStateException(e);}
                roles.revoked.add(new Actor(f,"two","checker","two"));
                return job;
            });
            try{future.get(10,java.util.concurrent.TimeUnit.SECONDS);}
            catch(java.util.concurrent.ExecutionException e){
                assertTrue(e.getCause() instanceof ResponseStatusException ||
                    "ReplyLost".equals(e.getCause().getClass().getSimpleName()));
            }
        }finally{roles.checked=null;}
        assertFalse(provider.accepted.containsKey(transferId),"Provider recorded transfer after withdrawal");
    }
}
