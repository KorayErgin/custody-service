package studio.custody;

import java.math.BigInteger;
import java.time.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:behavior;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@Import(BehaviorRiskTest.Setup.class)
class BehaviorRiskTest {
    @TestConfiguration static class Setup {
        @Bean @Primary Clock riskClock() {
            return Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"),ZoneOffset.UTC);
        }
    }
    @Autowired Ledger l;
    private int serial;

    @BeforeEach void setup() {
        l.db.update("delete from operation");
        l.db.update("delete from policy");
        l.db.update("delete from tenant");
        l.db.update("insert into tenant(firm) values('a'),('b')");
        l.db.update("insert into policy values('a','bitcoin','cold',100,5000,20,1)");
    }

    String history(String firm,String network,String wallet,String actor,String state,long age,int gross) {
        String id = "%032x".formatted(++serial);
        l.db.update("""
            insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,dispatched)
            values(?,?,'transfer',?,?,?,?,?,?,1,?,'{}',?,?)
            """,id,firm,network,wallet,actor,actor,state,gross-1,"0".repeat(64),l.now()-age,
            state.equals("SETTLED") ? l.now()-age : null);
        return id;
    }
    void check(int total,String exclude) {
        l.tx.executeWithoutResult(s -> {
            l.lock("a");
            BehaviorRisk.check(l,"a","bitcoin","w","actor",BigInteger.valueOf(total),exclude);
        });
    }
    void denied(String code,int total,String exclude) {
        var error=assertThrows(ResponseStatusException.class,()->check(total,exclude));
        assertEquals(409,error.getStatusCode().value());
        assertEquals(code,error.getReason());
    }
    @Test void actorRateSeparatesIntakeFromDispatch(){
        history("a","bitcoin","x","actor","READY",300,5);
        for(int i=0;i<4;i++)history("a","bitcoin","x","actor","READY",10,5);
        check(10,"");
        var id=history("a","bitcoin","x","actor","READY",10,5);
        denied("ANOMALY_ACTOR_RATE",10,"");
        check(10,id);
        for(int i=0;i<5;i++)history("a","bitcoin","x","actor","SETTLED",10,5);
        denied("ANOMALY_ACTOR_RATE",10,id);
    }
    @Test void walletAggregateIncludesFeesAndOtherActors(){
        history("a","bitcoin","w","x","PENDING",600,99);
        history("a","bitcoin","w","x","EXPIRED",50,98);
        history("a","bitcoin","w","x","REJECTED",50,98);
        history("a","bitcoin","w","x","SETTLED",599,30);
        history("a","bitcoin","w","y","SETTLED",5,40);
        check(30,"");
        denied("ANOMALY_SPLIT",31,"");
        denied("ANOMALY_SPLIT",31,"current");
    }
    @Test void tenantNetworkAndWalletAreIsolated(){
        for(int i=0;i<12;i++){
            history("b","bitcoin","w","actor","SETTLED",10,10);
            history("a","litecoin","w","actor","SETTLED",10,10);
            history("a","bitcoin","other","different","SETTLED",10,10);
        }
        check(90,"");
    }
    @Test void settledOnlyMedianKeepsExactAtomicUnits(){
        for(int i=0;i<8;i++)history("a","bitcoin","w","x","SETTLED",3600,10);
        history("a","bitcoin","w","x","SETTLED",30L*86400,10);
        history("a","bitcoin","w","x","UNKNOWN",3600,10);
        check(90,"");
        history("a","bitcoin","w","x","SETTLED",3600,99);
        check(50,"");
        denied("ANOMALY_AMOUNT",51,"");
        for(int i=0;i<6;i++)history("a","bitcoin","w","x","SETTLED",3600,11);
        history("a","bitcoin","w","x","SETTLED",3600,11);
        check(52,"");
        denied("ANOMALY_AMOUNT",53,"");
    }
}
