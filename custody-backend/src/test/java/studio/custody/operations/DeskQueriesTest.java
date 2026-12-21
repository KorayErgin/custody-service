package studio.custody.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.core.*;
import static org.junit.jupiter.api.Assertions.*;

class DeskQueriesTest {
    static final Actor ACTOR=new Actor("desk","risk","risk","local");
    static JdbcTemplate db;
    static OverviewApi api;

    @BeforeAll static void init(){
        var source=new DriverManagerDataSource("jdbc:h2:mem:desktest;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");
        Flyway.configure().dataSource(source).load().migrate();
        db=new JdbcTemplate(source);
        api=new OverviewApi(db,new ObjectMapper(),null,null,Clock.fixed(Instant.ofEpochSecond(5000),ZoneOffset.UTC),new MockEnvironment());
        db.update("insert into tenant(firm) values('desk'),('otherdesk')");
        db.update("insert into policy values('desk','bitcoin','cold',80,120,4,1)");
        for(int i=0;i<=501;i++){
            db.update("""
                insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created)
                values(?,?,'transfer','bitcoin','w','creator','person',?,12,1,?,'{"destination":"cold","security":"hidden"}',4900)
                ""","tx%04d".formatted(i),i==501?"otherdesk":"desk",i==500?"READY":"SETTLED","a".repeat(64));
        }
        db.update("insert into vault_domain(domain_id,firm) values('ox','otherdesk'),('dx','desk')");
        db.update("insert into bridge_inbox values('ox','other-event',1,'sample',?,101),('dx','own-event',1,'sample',?,101)",new byte[]{1},new byte[]{2});
        db.update("insert into audit_event(firm,actor,action_code,ts) values('desk','actor','A_B',4900),('otherdesk','other','A_B',4900),('desk','actor','AxB',4901)");
    }

    @Test void historyCanRead501stAndDoesNotExposeRawPayload(){
        var last=api.history(ACTOR,"transfers",10,"_");
        assertEquals(false,last.get("more"));
        assertEquals("desk",last.get("platform"));
        assertEquals(1,((List<?>)last.get("rows")).size());
        assertTrue(last.toString().contains("tx0500"));
        assertFalse(last.toString().contains("hidden"));
        assertTrue((Boolean)api.history(ACTOR,"transfers",9,"bitcoin").get("more"));
        assertEquals(0,((List<?>)api.history(ACTOR,"transfers",0,"tx0501").get("rows")).size());
        assertEquals(1,((List<?>)api.history(ACTOR,"events",0,"A_B").get("rows")).size());
        for(var kind:List.of("intents","wallets","alerts","reconciliations"))
            assertEquals(0,((List<?>)api.history(ACTOR,kind,0,"n").get("rows")).size());
    }

    @Test void authorityAndInvalidScope(){
        assertThrows(ResponseStatusException.class,()->api.history(ACTOR,"tenant",0,"_"));
        assertThrows(ResponseStatusException.class,()->api.history(ACTOR,"transfers",-1,"_"));
        assertThrows(ResponseStatusException.class,()->api.history(ACTOR,"events",0,"%"));
        Actor maker=new Actor("desk","m","maker","p");
        assertThrows(ResponseStatusException.class,()->api.history(maker,"transfers",0,"_"));
        assertFalse(api.desk(maker).containsKey("approvals"));
        assertThrows(ResponseStatusException.class,()->api.desk(new Actor("desk","x","unknown","x")));
    }

    @Test void deskShowsProviderPolicyWithoutLocalThreshold(){
        var out=new DeskQueries(api,db,"desk",5000).snapshot(List.of(),List.of());
        ControlService.enrich(db,"desk",out);
        assertEquals(false,out.get("frozen"));
        assertEquals(List.of(),out.get("policyReceipts"));
        assertTrue(out.get("integrations").toString().contains("own-event"));
        assertFalse(out.toString().contains("other-event"));
        assertTrue(out.get("approvals").toString().contains("RIPPLE_POLICY"));
        assertFalse(out.get("approvals").toString().contains("expires_at"));
        assertFalse(out.toString().contains("tx0501"));
        assertFalse(out.toString().contains("hidden"));
        assertFalse(out.toString().contains("otherdesk"));
    }

    @Test void neverInferFundsWhenHotSnapshotMissing(){
        var stale=new BalanceQuery.Summary("bitcoin","BTC","hot",1,1,null,"0",null,10L,"BALANCE_STALE");
        var out=new DeskQueries(api,db,"desk",5000).snapshot(List.of(stale),List.of());
        var liquidity=(Map<?,?>)((List<?>)out.get("liquidity")).getFirst();
        assertNull(liquidity.get("hot_available_atomic"));
        assertEquals("Güncel sıcak bakiye yok",liquidity.get("review"));
    }
}
