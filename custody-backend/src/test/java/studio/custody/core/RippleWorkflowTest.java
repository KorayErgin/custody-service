package studio.custody.core;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.vault.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:rippleworkflow;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "custody.approval-source=ripple"})
@ActiveProfiles("test")
@Import(RippleWorkflowTest.Setup.class)
class RippleWorkflowTest {
    static class Provider extends ProxyTest.Provider {
        int calls,reads,statuses;
        boolean lost,wrong,pending;
        @Override public Result status(Command c){statuses++;return super.status(c);}
        UUID domain,fixed;
        @Override public PolicyIntentPort policyIntents(){
            return new PolicyIntentPort(){
                public UUID domain(Command c){return domain;}
                public Receipt initiate(Command command,UUID expected){
                    assertEquals(domain,expected);
                    calls++;
                    if(lost)throw new IllegalStateException("lost");
                    UUID request=fixed==null?Ripple143Intents.key(command):fixed;
                    return new Receipt(command,domain,202,request,"{\"requestId\":\""+request+"\"}");
                }
                public Recovery lookup(Command c,UUID expected,UUID request){
                    reads++;
                    if(pending)return null;
                    return new Recovery(c,wrong?UUID.randomUUID():domain,request,UUID.randomUUID());
                }
            };
        }
        @Override public Result createWallet(Command c){throw new AssertionError("Direct creation is forbidden");}
        @Override public Result submit(Command c){throw new AssertionError("Direct submit is forbidden");}
    }
    @TestConfiguration static class Setup {
        @Bean Provider provider(){return new Provider();}
        @Bean DispatchAuthority authority(){return a->true;}
    }
    @Autowired Provider provider;
    @Autowired Ledger l;
    @Autowired Dispatcher worker;
    @Autowired ControlService controls;
    Actor maker,risk;
    String firm;
    @BeforeEach void seed(){
        assertTrue(l.ripple);
        firm=UUID.randomUUID().toString();
        maker=new Actor(firm,"starter","maker","person");
        risk=new Actor(firm,"risk","risk","officer");
        l.db.update("insert into tenant(firm) values(?)",firm);
        l.db.update("insert into policy values(?,'bitcoin','cold',80,120,4,1)",firm);
        provider.calls=provider.reads=provider.statuses=0;
        provider.lost=provider.wrong=provider.pending=false;
        provider.fixed=null;
        provider.domain=UUID.randomUUID();
        l.db.update("insert into vault_domain(domain_id,firm) values(?,?)",provider.domain.toString(),firm);
        l.db.update("insert into asset_control values(?,'bitcoin','cold','BTC',?,1,true,?)",firm,provider.domain.toString(),l.now());
    }
    Ledger.Op wallet(){
        var b=l.json.createObjectNode().put("network","bitcoin");
        var r=l.write(maker,"new-wallet","wallet",b,()->l.prepare(maker,b,false));
        return l.get(firm,r.required("id").asText(),"wallet");
    }
    @Test void walletReceiptCannotFinalizeAndOnlyStatusCanProveRejection(){
        var w=wallet();
        worker.process(w);
        var pending=l.get(firm,w.id(),"wallet");
        assertEquals("UNKNOWN",pending.state());
        assertEquals(1,provider.calls);
        assertThrows(ResponseStatusException.class,()->worker.finish(pending,new VaultPort.Result(w.command(),"REJECTED",null)));
        worker.finish(pending,new VaultPort.Result(w.command(),"REJECTED",null,
            new VaultPort.FinalRejection(w.digest(),Ledger.hash("no-account"),0)));
        assertEquals("REJECTED",l.get(firm,w.id(),"wallet").state());
    }
    @Test void policyWorkflowDoesNotWaitForProxyVotesAndReservesUntilFinality(){
        var w=wallet();
        worker.process(w);
        worker.finish(l.get(firm,w.id(),"wallet"),new VaultPort.Result(w.command(),"ACTIVE",null));
        var b=l.json.createObjectNode().put("network","bitcoin").put("wallet",w.id()).put("amount_atomic","10").put("destination","cold");
        var result=l.write(maker,"send","transfer",b,()->l.prepare(maker,b,true));
        var op=l.get(firm,result.get("id").asText(),"transfer");
        assertEquals("READY",op.state());
        assertEquals("RIPPLE_DECISION_ONLY",assertThrows(ResponseStatusException.class,
            ()->l.decide(maker,op.id(),op.digest(),"approve")).getReason());
        worker.process(op);
        assertEquals("UNKNOWN",l.get(firm,op.id(),"transfer").state());
        assertThrows(ResponseStatusException.class,()->worker.process(op));
        assertEquals(2,provider.calls);
        worker.process(l.get(firm,op.id(),"transfer"));
        assertEquals("SETTLED",l.get(firm,op.id(),"transfer").state());
    }
    @Test void stopAfterCreationBlocksAllNewProviderWrites(){
        var w=wallet();
        controls.stop(risk,"stop",l.json.createObjectNode().put("scope","NETWORK").put("target","bitcoin").put("reason","safety stop"));
        assertEquals("SCOPE_STOPPED",assertThrows(ResponseStatusException.class,()->worker.process(w)).getReason());
        assertEquals(0,provider.calls);
        assertEquals("POLICY_UNAVAILABLE",assertThrows(ResponseStatusException.class,()->controls.policy(risk,w.id())).getReason());
    }
    @Test void independentClosingCannotMatchWithMissingWrongOrDuplicateEvidence(){
        var w=wallet();
        worker.process(w);
        worker.finish(l.get(firm,w.id(),"wallet"),new VaultPort.Result(w.command(),"ACTIVE",null));
        var day=java.time.LocalDate.now(l.clock.withZone(java.time.ZoneOffset.UTC)).minusDays(1);
        var db=l.db;
        db.update("insert into book_scope values(?,?,100,1)",w.id(),day);
        db.update("insert into custody_close_required values(?,?)",w.id(),day);
        db.update("insert into book_close values(?,?,100,0,1,?)",w.id(),day,Ledger.hash("ledger"));
        db.update("insert into provider_close values(?,?,100,1,?)",w.id(),day,Ledger.hash("provider"));
        l.booksEnabled=true;
        try{
            var books=new DailyBooks(l);
            assertEquals("SOURCE_MISSING",books.run(risk,w.id()).path("reason").asText());
            db.update("insert into custody_close values(?,?,'CHAIN',1,100,?)",w.id(),day,Ledger.hash("ledger"));
            db.update("insert into custody_close values(?,?,'PLATFORM',1,99,?)",w.id(),day,Ledger.hash("platform"));
            assertEquals("BAD_EVIDENCE",books.run(risk,w.id()).path("reason").asText());
            db.update("update custody_close set evidence_digest=? where wallet=? and source_name='CHAIN'",Ledger.hash("chain"),w.id());
            assertEquals("BALANCE_MISMATCH",books.run(risk,w.id()).path("reason").asText());
            db.update("update custody_close set units=100 where wallet=?",w.id());
            assertEquals("MATCH",books.run(risk,w.id()).path("reason").asText());
        }finally{l.booksEnabled=false;}
    }
    @Test void managementOperatorsCannotBeBlockedByClientRule(){
        l.db.update("insert into platform_identity values(?,'risk','officer','risk',?)",firm,l.now()+60);
        var b=l.json.createObjectNode().put("kind","BLOCK_CLIENT").put("target","risk").put("value","BLOCK").put("reason","lockout test");
        assertEquals("CLIENT_NOT_ELIGIBLE",assertThrows(ResponseStatusException.class,
            ()->controls.change(risk,"block",b)).getReason());
    }
    @Test void receiptUnique(){
        var w=wallet();
        provider.fixed=Ripple143Intents.key(w.command());
        worker.process(w);
        var b=l.json.createObjectNode().put("network","bitcoin");
        var second=l.write(maker,"second-wallet","wallet",b,()->l.prepare(maker,b,false));
        assertEquals("INTENT_UNCONFIRMED",assertThrows(ResponseStatusException.class,()->worker.process(l.get(firm,second.required("id").asText(),"wallet"))).getReason());
        assertEquals(2,provider.calls);
        var held=l.get(firm,second.required("id").asText(),"wallet");
        assertEquals("UNKNOWN",held.state());
        assertThrows(ResponseStatusException.class,()->worker.process(held));
        assertThrows(ResponseStatusException.class,()->worker.finish(held,new VaultPort.Result(held.command(),"ACTIVE",null)));
        assertEquals("UNKNOWN",l.get(firm,held.id(),"wallet").state());
        assertEquals(1,l.db.queryForObject("select count(*) from policy_receipt p join operation o on o.id=p.operation_id where o.firm=?",Integer.class,firm),"remote request binding");
    }
    @Test void missingOrDifferentConfiguredDomainBlocksBeforeSending(){
        var w=wallet();
        provider.domain=UUID.randomUUID();
        l.db.update("insert into vault_domain(domain_id,firm) values(?,?)",provider.domain.toString(),firm);
        assertThrows(ResponseStatusException.class,()->worker.process(w));
        l.db.update("delete from asset_control where firm=?",firm);
        l.db.update("delete from vault_domain where firm=?",firm);
        assertThrows(ResponseStatusException.class,()->worker.process(w));
        assertEquals(0,provider.calls);
        assertEquals("READY",l.get(firm,w.id(),"wallet").state());
        assertEquals(0,l.db.queryForObject("select count(*) from policy_dispatch where operation_id=?",Integer.class,w.id()));
    }
    @Test void lostReceiptRequiresBoundLookupBeforeStatusAndNeverResubmits(){
        var w=wallet();
        worker.process(w);
        worker.finish(l.get(firm,w.id(),"wallet"),new VaultPort.Result(w.command(),"ACTIVE",null));
        var b=l.json.createObjectNode().put("network","bitcoin").put("wallet",w.id()).put("amount_atomic","10").put("destination","cold");
        var result=l.write(maker,"send","transfer",b,()->l.prepare(maker,b,true));
        String id=result.required("id").asText();
        provider.lost=true;
        assertThrows(IllegalStateException.class,()->worker.process(l.get(firm,id,"transfer")));
        var held=l.get(firm,id,"transfer");
        provider.pending=true;
        assertThrows(ResponseStatusException.class,()->worker.process(held));
        assertEquals("UNKNOWN",l.get(firm,id,"transfer").state());
        assertEquals(0,provider.statuses);
        provider.pending=false;
        worker.process(held);
        assertEquals(2,provider.reads);
        assertEquals(1,provider.statuses);
        assertEquals(2,provider.calls);
        assertEquals("SETTLED",l.get(firm,id,"transfer").state());
        assertEquals(Ripple143Intents.key(held.command()).toString(),l.db.queryForObject(
            "select request_id from policy_receipt where operation_id=?",String.class,id));
    }
    @Test void conflictingLookupPermanentlyHoldsReceipt(){
        var w=wallet();
        provider.lost=true;
        assertThrows(IllegalStateException.class,()->worker.process(w));
        var held=l.get(firm,w.id(),"wallet");
        provider.wrong=true;
        assertThrows(ResponseStatusException.class,()->worker.process(held));
        provider.wrong=false;
        assertThrows(ResponseStatusException.class,()->worker.process(held));
        assertEquals(1,provider.reads);
        assertEquals(0,provider.statuses);
        assertEquals(1,provider.calls);
    }
    @Test void staleSnapshot(){
        var w=wallet();
        worker.process(w);
        worker.finish(l.get(firm,w.id(),"wallet"),new VaultPort.Result(w.command(),"ACTIVE",null));
        var b=l.json.createObjectNode().put("network","bitcoin").put("wallet",w.id()).put("amount_atomic","59").put("destination","cold");
        l.write(maker,"send","transfer",b,()->l.prepare(maker,b,true));
        var current=l.get(firm,w.id(),"wallet");
        assertEquals(1L,current.balanceVersion());
        assertEquals("BALANCE_UNVERIFIED",assertThrows(ResponseStatusException.class,()->l.available(current,new VaultPort.Balance(firm,w.id(),"bitcoin",java.math.BigInteger.valueOf(39),1,l.now()))).getReason());
        assertNull(new BalanceQuery(l).balances(risk).getFirst().available_atomic(),"contradictory balance");
        var held=l.get(firm,w.id(),"wallet");
        assertThrows(ResponseStatusException.class,()->l.available(held,new VaultPort.Balance(firm,w.id(),"bitcoin",java.math.BigInteger.valueOf(100),1,l.now())));
        assertEquals("40",l.available(held,new VaultPort.Balance(firm,w.id(),"bitcoin",java.math.BigInteger.valueOf(100),2,l.now())).toString());
    }
}
