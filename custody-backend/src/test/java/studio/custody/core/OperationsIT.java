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
@Import(OperationsIT.Setup.class)
class OperationsIT {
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
        @Bean ReservationIT.Roles roles(){return new ReservationIT.Roles();}
    }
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
    @Test void lostReceiptNeverResubmitsAndRevisionAloneCannotRelease(){
        int initial=provider.submissions;
        var op=approve();
        blocked("NOT_FOUND",()->api.status(new Actor("other","x","risk","x"),op.id()));
        blocked("ASSET_CHANGE_PENDING",this::wallet);
        blocked("INTENT_UNKNOWN",()->dispatcher.process(op));
        var pending=l.get(f,op.id(),"asset");
        assertEquals("UNKNOWN",pending.state());
        provider.wrong=true;
        blocked("INTENT_UNCONFIRMED",()->dispatcher.process(pending));
        provider.wrong=false;
        dispatcher.process(pending);
        assertEquals(initial+1,provider.submissions);
        assertEquals("ACCEPTED",l.get(f,op.id(),"asset").state());
        UUID other=UUID.randomUUID();
        l.db.update("insert into vault_domain values(?,?,'cold')",other.toString(),f);
        assertThrows(IllegalArgumentException.class,()->bindings.bind(op.command(),other,VaultReferences.Kind.INTENT,other));
        bindings.bind(op.command(),domain,VaultReferences.Kind.INTENT,other);
        l.db.update("update asset_control set revision=2 where firm=?",f);
        blocked("ASSET_CHANGE_PENDING",this::wallet);
        blocked("ASSET_CHANGE_PENDING",()->remove("again"));
        l.db.update("insert into asset_resolution values(?,2,false,?)",op.id(),Ledger.hash("fixture"));
        assertEquals("READY",wallet().path("state").asText());
    }
    @Test void rejectStaleSyncAndRecheckBeforeExternalWrite(){
        var op=approve();
        int before=provider.submissions;
        l.db.update("update node_snapshot set height=0,tip=0 where firm=?",f);
        blocked("NODE_INVALID",()->dispatcher.process(op));
        l.db.update("update node_snapshot set height=100,tip=110 where firm=?",f);
        blocked("NODE_UNSYNCED",()->dispatcher.process(op));
        l.db.update("update node_snapshot set tip=100,observed_at=observed_at-31 where firm=?",f);
        blocked("NODE_STALE",()->dispatcher.process(op));
        l.db.update("delete from node_snapshot where firm=?",f);
        blocked("NODE_MISSING",()->dispatcher.process(op));
        assertEquals(before,provider.submissions);
        dispatcher.defer(op,new ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY,"private-fixture"));
        assertEquals("INTERNAL",l.db.queryForObject("select reason from audit_event where firm=? and action_code='HELD'",String.class,f));
    }
    @Test void removalRequiresCurrentClearanceAndNoExposure(){
        l.db.update("update asset_control set clearance_at=null where firm=?",f);
        blocked("ASSET_CLEARANCE_REQUIRED",()->remove("missing"));
        l.db.update("update asset_control set clearance_at=? where firm=?",l.now(),f);
        var id=wallet().path("id").asText();
        blocked("ASSET_IN_USE",()->remove("pending"));
        dispatcher.process(l.get(f,id,"wallet"));
        blocked("ASSET_IN_USE",()->remove("unknown"));
        proxy.balance(maker,id);
        blocked("ASSET_IN_USE",()->remove("funded"));
    }
}
