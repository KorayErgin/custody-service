package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.vault.VaultPort;
import studio.custody.vault.VaultReferences;
import static org.junit.jupiter.api.Assertions.*;

/** Real PostgreSQL and application services. Identities and providers are synthetic. */
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.bridge.enabled=false"})
@Import(MultiPlatformIT.Setup.class)
class MultiPlatformIT {
    static final Instant NOW=Instant.parse("2026-12-21T12:00:00Z");
    static final String NETWORK="bitcoin";

    static class Provider extends ReservationIT.Provider {
        final Map<String,ReservationIT.Provider> routes=new ConcurrentHashMap<>();
        @Override public VaultPort hot(String firm,String network){
            assertEquals(NETWORK,network);
            return routes.get(firm);
        }
    }
    static class Hot extends ReservationIT.Provider {
        final String owner;
        final Set<String> wallets=ConcurrentHashMap.newKeySet();
        Hot(String owner){this.owner=owner;}
        public Result createWallet(Command c){
            assertEquals(owner,c.firm());
            assertTrue(wallets.add(c.id()));
            return super.createWallet(c);
        }
        public Balance balance(String firm,String wallet,String network){
            assertEquals(owner,firm);
            assertTrue(wallets.contains(wallet));
            return new Balance(firm,wallet,network,BigInteger.valueOf(75),1,NOW.getEpochSecond());
        }
        public Quote quote(String firm,String wallet,String network,String alias,BigInteger amount){
            assertEquals(owner,firm);
            assertTrue(wallets.contains(wallet));
            assertEquals("online",alias);
            return new Quote(firm,wallet,network,alias,amount,"online-address",2,BigInteger.ONE,NOW.getEpochSecond()+60);
        }
    }
    @TestConfiguration static class Setup {
        @Bean @Primary Clock fixedClock(){return Clock.fixed(NOW,ZoneOffset.UTC);}
        @Bean Provider provider(){return new Provider();}
        @Bean ReservationIT.Roles roles(){return new ReservationIT.Roles();}
    }
    @Autowired Ledger ledger;
    @Autowired ProxyApi api;
    @Autowired Dispatcher dispatcher;
    @Autowired Provider provider;
    @Autowired VaultReferences bindings;

    Actor platform(String firm){
        ledger.db.update("insert into tenant(firm) values(?)",firm);
        ledger.db.update("insert into policy values(?,?,'offline',100,100,100,1)",firm,NETWORK);
        ledger.db.update("insert into hot_policy values(?,?,'online',20,30,10,2)",firm,NETWORK);
        provider.routes.put(firm,new Hot(firm));
        return new Actor(firm,"shared-maker","maker","owner");
    }
    Ledger.Op open(Actor actor,String mode){
        var body=ledger.json.createObjectNode().put("network",NETWORK);
        if(mode.equals("hot"))body.put("mode",mode);
        var created=(JsonNode)api.create(actor,"shared-wallet-"+mode,body);
        String id=created.get("id").asText();
        dispatcher.process(ledger.get(actor.firm(),id,"wallet"));
        var w=ledger.wallet(actor.firm(),id,NETWORK);
        assertEquals(mode,w.walletMode());
        assertEquals(mode,ledger.parse(w.payload()).path("mode").asText());
        return w;
    }
    Ledger.Op send(Actor actor,Ledger.Op w,String key,int amount){
        var body=ledger.json.createObjectNode().put("network",NETWORK).put("wallet",w.id())
            .put("destination","hot".equals(w.walletMode())?"online":"offline")
            .put("amount_atomic",Integer.toString(amount));
        var created=(JsonNode)api.transfer(actor,key,body);
        return ledger.get(actor.firm(),created.get("id").asText(),"transfer");
    }
    void approve(String firm,Ledger.Op op,String name){
        var checker=new Actor(firm,name,"checker",name);
        var body=ledger.json.createObjectNode().put("digest",op.digest()).put("decision","approve");
        ledger.write(checker,"approve-"+op.id()+name,"decision/"+op.id(),body,
            ()->()->ledger.decide(checker,op.id(),op.digest(),"approve"));
    }
    static ResponseStatusException blocked(int code,Executable action){
        var e=assertThrows(ResponseStatusException.class,action);
        assertEquals(code,e.getStatusCode().value());
        return e;
    }
    @Test void sharedKeysAndIdentitiesRemainIsolatedAcrossBothModesAndRecovery(){
        Actor a=platform("multi-a"),b=platform("multi-b");
        for(String mode:List.of("hot","cold")){
            var first=open(a,mode);
            var second=open(b,mode);
            assertNotEquals(first.id(),second.id());
            blocked(404,()->api.balance(b,first.id()));
            blocked(404,()->send(a,second,"foreign-"+mode,9));
            for(var w:List.of(first,second)){
                Actor actor=w==first?a:b,other=w==first?b:a;
                String key="shared-transfer-"+mode;
                var op=send(actor,w,key,9);
                assertEquals(op,send(actor,w,key,9));
                assertEquals(mode,op.walletMode());
                assertEquals(mode,ledger.parse(op.payload()).path("mode").asText("cold"));
                if(mode.equals("cold"))assertFalse(ledger.parse(op.payload()).has("mode"));
                assertEquals("hot".equals(mode)?"65":"90",
                    ((Map<?,?>)api.balance(actor,w.id())).get("available_atomic"));
                blocked(404,()->api.status(other,op.id()));
                blocked(404,()->approve(other.firm(),op,"first"));
                approve(actor.firm(),op,"first");
                assertEquals("PENDING",ledger.get(actor.firm(),op.id(),"transfer").state());
                approve(actor.firm(),op,"second");
                var ready=ledger.get(actor.firm(),op.id(),"transfer");
                assertEquals("READY",ready.state());
                var selected="hot".equals(mode)?provider.routes.get(actor.firm()):provider;
                // The fake commits submit then loses the reply. Recovery must query this same port.
                assertThrows(RuntimeException.class,()->dispatcher.process(ready));
                assertEquals(ready.command(),selected.accepted.get(op.id()));
                var unknown=ledger.get(actor.firm(),op.id(),"transfer");
                assertEquals("UNKNOWN",unknown.state());
                dispatcher.process(unknown);
                assertEquals("SETTLED",ledger.get(actor.firm(),op.id(),"transfer").state());
                assertEquals(1,selected.attempts.get(op.id()).get());
            }
        }
    }
    @Test void feeInclusiveHotAndCombinedCeilings(){
        var a=platform("multi-limits");
        var hot=open(a,"hot");
        var cold=open(a,"cold");
        assertEquals("LIMIT",blocked(409,()->send(a,hot,"hot-too-large",20)).getReason());
        send(a,hot,"hot-at-single",19);
        assertEquals("LIMIT",blocked(409,()->send(a,hot,"hot-over-day",10)).getReason());
        send(a,hot,"hot-at-day",9);
        assertEquals("LIMIT",blocked(409,()->send(a,cold,"combined-over",70)).getReason());
        send(a,cold,"combined-at",69);
    }
    @Test void platformRevisionInvalidatesPreviouslyApprovedHotOrders(){
        var a=platform("multi-revision");
        var op=send(a,open(a,"hot"),"revision-transfer",9);
        approve(a.firm(),op,"first");
        approve(a.firm(),op,"second");
        ledger.db.update("update policy set revision=revision+1 where firm=?",a.firm());
        var ready=ledger.get(a.firm(),op.id(),"transfer");
        assertEquals("STALE",blocked(409,()->dispatcher.process(ready)).getReason());
        assertFalse(provider.routes.get(a.firm()).attempts.containsKey(op.id()));
    }
    @Test void auditSequenceDoesNotRevealOtherPlatforms(){
        var a=platform("audit-a");
        var b=platform("audit-b");
        ledger.audit(a,"FIRST",null,null);
        ledger.audit(b,"PRIVATE",null,null);
        ledger.audit(a,"LAST",null,null);
        var events=ledger.json.valueToTree(api.events(new Actor(a.firm(),"risk","risk","risk")));
        assertEquals(2,events.size());
        assertEquals(2,events.get(0).path("seq").asInt());
        assertEquals(1,events.get(1).path("seq").asInt());
    }
    @Test void missingHotRouteNeverUsesCold(){
        var a=platform("multi-offline");
        provider.routes.remove(a.firm());
        blocked(503,()->open(a,"hot"));
        assertEquals(0,ledger.db.queryForObject("select count(*) from operation where firm=?",Integer.class,a.firm()));
        open(a,"cold");
    }
    @Test void accountBindingRequiresBothPlatformAndWalletMode(){
        var a=platform("multi-domain-a");
        var b=platform("multi-domain-b");
        var w=open(a,"hot");
        UUID cold=new UUID(17,1),foreign=new UUID(17,2),hot=new UUID(17,3),entity=new UUID(17,4);
        String insert="insert into vault_domain(domain_id,firm,wallet_mode) values(?,?,?)";
        ledger.db.update(insert,cold.toString(),a.firm(),"cold");
        ledger.db.update(insert,foreign.toString(),b.firm(),"hot");
        ledger.db.update(insert,hot.toString(),a.firm(),"hot");
        for(UUID domain:List.of(cold,foreign)){
            assertThrows(IllegalArgumentException.class,
                ()->bindings.bind(w.command(),domain,VaultReferences.Kind.ACCOUNT,entity));
        }
        bindings.bind(w.command(),hot,VaultReferences.Kind.ACCOUNT,entity);
        assertEquals(List.of(hot.toString()),ledger.db.queryForList(
            "select domain_id from vault_reference where operation_id=?",String.class,w.id()));
    }
    @Test void modeTamperingAndClientOverridesCannotReroute(){
        var a=platform("multi-tamper");
        var w=open(a,"hot");
        var body=ledger.json.createObjectNode().put("network",NETWORK).put("wallet",w.id())
            .put("destination","online").put("amount_atomic","1").put("mode","cold");
        blocked(400,()->api.transfer(a,"override-mode",body));
        body.remove("mode");
        body.put("firm","another-platform");
        blocked(400,()->api.transfer(a,"override-firm",body));
        var op=send(a,w,"tamper-transfer",4);
        ledger.db.update("update operation set wallet_mode='cold' where id=?",op.id());
        try{
            blocked(409,()->api.status(a,op.id()));
        }finally{
            ledger.db.update("update operation set wallet_mode='hot' where id=?",op.id());
        }
    }

    @Autowired RebalanceService rebalances;
    @Test void ordinaryTransfersCannotUseAnInternalAddressEvenWhenRegisteredAfterApproval(){
        var a=platform("reserved-route");
        var hot=open(a,"hot");
        var cold=open(a,"cold");
        var op=send(a,cold,"before-route",3);
        approve(a.firm(),op,"one");
        approve(a.firm(),op,"two");
        var ready=ledger.get(a.firm(),op.id(),"transfer");
        ledger.db.update("insert into rebalance_route values(?,?,?,'test-address',1)",a.firm(),cold.id(),hot.id());
        assertEquals("REBALANCE_ROUTE",blocked(409,()->send(a,cold,"after-route",3)).getReason());
        assertEquals("REBALANCE_ROUTE",blocked(409,()->dispatcher.process(ready)).getReason());
        assertFalse(provider.attempts.containsKey(op.id()));
    }

    @Test void internalMoveRequiresAnOwnedOppositeWalletAndStableRoute(){
        var a=platform("move-test");
        var hot=open(a,"hot");
        var cold=open(a,"cold");
        var b=platform("move-other");
        var other=open(b,"hot");
        var body=ledger.json.createObjectNode().put("wallet",cold.id()).put("target_wallet",hot.id()).put("amount_atomic","3");
        blocked(409,()->rebalances.request(a,"move",body));
        ledger.db.update("insert into rebalance_route values(?,?,?,'test-address',1)",a.firm(),cold.id(),hot.id());
        blocked(409,()->rebalances.request(a,"foreign",body.deepCopy().put("target_wallet",other.id())));
        blocked(400,()->rebalances.request(a,"address",body.deepCopy().put("address","wrong")));
        var result=rebalances.request(a,"move",body);
        assertEquals("PENDING",result.required("state").asText());
        assertEquals(result,rebalances.request(a,"move",body));
        var op=ledger.get(a.firm(),result.required("id").asText(),"transfer");
        approve(a.firm(),op,"one");
        approve(a.firm(),op,"two");
        var ready=ledger.get(a.firm(),op.id(),"transfer");
        ledger.db.update("update rebalance_route set revision=2 where firm=?",a.firm());
        assertEquals("REBALANCE_ROUTE",blocked(409,()->dispatcher.process(ready)).getReason());
        assertFalse(provider.attempts.containsKey(op.id()));
    }

    @Test void bothWalletsRequireBoundCreditAndFourFeedCut(){
        var actor=platform("move-cut");
        var risk=new Actor(actor.firm(),"auditor","risk","officer");
        var source=open(actor,"cold");
        var target=open(actor,"hot");
        var db=ledger.db;
        db.update("insert into rebalance_route values(?,?,?,'test-address',1)",actor.firm(),source.id(),target.id());
        var body=ledger.json.createObjectNode().put("wallet",source.id()).put("target_wallet",target.id()).put("amount_atomic","10");
        var result=rebalances.request(actor,"transfer-cut",body);
        var op=ledger.get(actor.firm(),result.required("id").asText(),"transfer");
        approve(actor.firm(),op,"one");
        approve(actor.firm(),op,"two");
        provider.immediate.add(op.id());
        dispatcher.process(ledger.get(actor.firm(),op.id(),"transfer"));
        assertEquals("SETTLED",ledger.get(actor.firm(),op.id(),"transfer").state());

        var tomorrow=new Ledger(db,ledger.tx,ledger.json,Clock.fixed(NOW.plusSeconds(86400),ZoneOffset.UTC),ledger.ports,ledger.archive);
        tomorrow.booksEnabled=true;
        tomorrow.fourWay=true;
        var books=new DailyBooks(tomorrow);
        LocalDate day=LocalDate.ofInstant(NOW,ZoneOffset.UTC);
        for(var wallet:List.of(source.id(),target.id())){
            boolean outbound=source.id().equals(wallet);
            int units=outbound?89:50;
            db.update("insert into book_scope values(?,?,?,1)",wallet,day,outbound?100:50);
            db.update("insert into custody_close_required values(?,?)",wallet,day);
            db.update("insert into book_close values(?,?,?,0,2,?)",wallet,day,units,Ledger.hash("ledger"+wallet));
            db.update("insert into provider_close values(?,?,?,2,?)",wallet,day,units,Ledger.hash("vault"+wallet));
            for(String feed:List.of("CHAIN","PLATFORM"))
                db.update("insert into custody_close values(?,?,?,2,?,?)",wallet,day,feed,units,Ledger.hash(feed+wallet));
        }
        db.update("insert into book_debit values(?,?,?,?,10,1)",op.id(),source.id(),day,op.digest());
        for(var wallet:List.of(source.id(),target.id()))
            assertEquals("REBALANCE_UNMATCHED",books.run(risk,wallet).required("reason").asText());
        db.update("""
            insert into rebalance_credit(operation_id,target_wallet,business_day,amount,digest,evidence_digest)
            values(?,?,?,10,?,?)
            """,op.id(),target.id(),day,op.digest(),Ledger.hash("credit"+op.id()));
        assertEquals("REBALANCE_UNMATCHED",books.run(risk,source.id()).required("reason").asText());
        db.update("update book_close set credits=10 where wallet=?",target.id());
        assertEquals("REBALANCE_UNMATCHED",books.run(risk,source.id()).required("reason").asText());
        db.update("update book_close set closing=60 where wallet=?",target.id());
        db.update("update provider_close set units=60 where wallet=?",target.id());
        db.update("update custody_close set units=60 where wallet=?",target.id());
        // A25 splitClose. A caller rollback must revert both closes and their audit events.
        tomorrow.tx.executeWithoutResult(tx->{
            assertEquals("MATCH",books.run(risk,target.id()).required("reason").asText());
            assertEquals("MATCH",books.status(source.id()).required("reason").asText());
            tx.setRollbackOnly();
        });
        for(var wallet:List.of(source.id(),target.id()))
            assertFalse(books.status(wallet).required("current").asBoolean());
        assertEquals("MATCH",books.run(risk,source.id()).required("reason").asText());
        assertEquals("MATCH",books.status(target.id()).required("reason").asText());
        assertThrows(org.springframework.dao.DataAccessException.class,
            ()->db.update("update provider_close set units=59 where wallet=?",target.id()));
        for(var wallet:List.of(source.id(),target.id())){
            DailyBooks.guard(tomorrow,wallet);
            assertEquals("MATCH",books.run(risk,wallet).required("reason").asText());
            assertEquals("MATCH",books.run(risk,wallet).required("reason").asText());
            assertEquals(1,db.queryForObject("select count(*) from audit_event where ref=? and action_code='BOOK_MATCH'",Integer.class,wallet));
            String expected=Ledger.hash("v2|"+wallet+"|"+day+"|2|BOOK="+Ledger.hash("ledger"+wallet)
                +"|PROVIDER="+Ledger.hash("vault"+wallet)+"|CHAIN="+Ledger.hash("CHAIN"+wallet)
                +"|PLATFORM="+Ledger.hash("PLATFORM"+wallet));
            assertEquals(expected,db.queryForObject("select evidence from book_result where wallet=?",String.class,wallet));
        }
    }
}
