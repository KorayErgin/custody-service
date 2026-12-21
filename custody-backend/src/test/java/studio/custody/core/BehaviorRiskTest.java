package studio.custody.core;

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
        l.db.update("delete from risk_profile");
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

    private void profile(boolean protect) {
        l.db.update("""
            insert into risk_profile(firm,network,revision,actor_max,split_count,median_multiple,
                                     mad_multiple,min_samples,protect_destination)
            values('a','bitcoin',1,2,3,5,3,5,?)
            """,protect);
    }
    private String evaluate(int amount,String address,long revision,String expected) {
        return l.tx.execute(t->{
            l.lock("a");
            return BehaviorRisk.check(l,"a","bitcoin","w","actor",BigInteger.valueOf(amount),
                expected==null?"":"current",address,revision,expected);
        });
    }
    private void blocked(String reason,org.junit.jupiter.api.function.Executable call) {
        var e=assertThrows(ResponseStatusException.class,call);
        assertEquals(reason,e.getReason());
    }
    @Test void pinnedProfileCannotChangeOrDisappearBetweenChecks(){
        String legacy=evaluate(10,"one",1,null);
        assertEquals("default-v1",legacy);
        profile(false);
        String pin=evaluate(10,"one",1,null);
        assertEquals(pin,evaluate(10,"one",1,pin));
        blocked("ANOMALY_PROFILE_CHANGED",()->evaluate(10,"one",1,legacy));
        l.db.update("update risk_profile set revision=2");
        blocked("ANOMALY_PROFILE_CHANGED",()->evaluate(10,"one",1,pin));
        String second=evaluate(10,"one",1,null);
        l.db.update("update risk_profile set actor_max=3");
        blocked("ANOMALY_PROFILE_CHANGED",()->evaluate(10,"one",1,second));
        l.db.update("delete from risk_profile");
        blocked("ANOMALY_PROFILE_CHANGED",()->evaluate(10,"one",1,pin));
    }
    @Test void configuredVelocityOnlyAppliesToSelectedFirmAndNetwork(){
        profile(false);
        for(int i=0;i<2;i++){
            history("a","bitcoin","other","actor","PENDING",10,5);
            history("b","bitcoin","other","actor","PENDING",10,5);
            history("a","solana","other","actor","PENDING",10,5);
        }
        denied("ANOMALY_ACTOR_RATE",10,"");
        BehaviorRisk.check(l,"b","bitcoin","w","actor",BigInteger.TEN,"");
        BehaviorRisk.check(l,"a","solana","w","actor",BigInteger.TEN,"");
    }
    @Test void robustMedianDeviationIsExactAndRepeatable(){
        profile(false);
        // median 10.5, MAD 1.5. Threshold 10.5 + 3 * 1.5 = 15.
        for(int amount:new int[]{8,9,10,11,12,99})
            history("a","bitcoin","w","other","SETTLED",1000,amount);
        for(int i=0;i<3;i++){
            var pin=evaluate(15,"one",1,null);
            blocked("ANOMALY_DEVIATION",()->evaluate(16,"one",1,null));
            blocked("ANOMALY_DEVIATION",()->evaluate(16,"one",1,pin));
        }
    }
    @Test void zeroMadHasOneAtomicUnitFloorAndRequiresHistory(){
        profile(false);
        for(int i=0;i<4;i++)history("a","bitcoin","w","other","SETTLED",1000,10);
        check(80,"");
        history("a","bitcoin","w","other","SETTLED",1000,10);
        check(13,"");
        denied("ANOMALY_DEVIATION",14,"");
    }
    @Test void protectedDestinationRequiresExactPriorSettlement(){
        profile(true);
        history("b","bitcoin","w","actor","SETTLED",10,10);
        blocked("ANOMALY_NO_DESTINATION_HISTORY",()->evaluate(10,"one",1,null));
        var id=history("a","bitcoin","w","other","SETTLED",1000,10);
        String payload=l.json.createObjectNode().put("id",id).put("firm","a").put("network","bitcoin")
            .put("maker","other").put("person","other").put("wallet","w").put("created",l.now()-1000)
            .put("policy","proxy-5").put("amount","9").put("fee","1")
            .put("address","one").put("revision",1).toString();
        l.db.update("update operation set payload=?,digest=? where id=?",payload,Ledger.hash(payload),id);
        var pin=evaluate(10,"one",1,null);
        assertEquals(pin,evaluate(10,"one",1,pin));
        blocked("ANOMALY_DESTINATION",()->evaluate(10,"two",1,null));
        blocked("ANOMALY_DESTINATION",()->evaluate(10,"one",2,pin));
    }

    private void baseline(int gross) {
        profile(false);
        for(int i=0;i<9;i++)history("a","bitcoin","w","other","SETTLED",9000+i,gross);
    }

    @Test void gradualIncreaseChecksExactCusumBoundaryAtBothStages(){
        baseline(10);
        // Old median 10 and scale 1. The last four increments are 0,1,1,2.
        int age=2400;
        for(int amount:new int[]{11,12,12,13})
            history("a","bitcoin","w","other","SETTLED",age-=100,amount);
        var pin=evaluate(12,"one",1,null); // 5 passes
        assertEquals(pin,evaluate(12,"one",1,pin));
        blocked("ANOMALY_DRIFT",()->evaluate(13,"one",1,null)); // 6 blocked
        blocked("ANOMALY_DRIFT",()->evaluate(13,"one",1,pin));
        evaluate(10,"one",1,null);
    }

    @Test void normalFluctuationsResetDriftAndOldProfileCannotDispatch(){
        baseline(10);
        int age=2400;
        for(int amount:new int[]{13,13,5,11})
            history("a","bitcoin","w","other","SETTLED",age-=100,amount);
        var pin=evaluate(13,"one",1,null);
        assertEquals(pin,evaluate(13,"one",1,pin));
        var old=Ledger.hash("risk-v1|1|2|3|5|3|5|false");
        blocked("ANOMALY_PROFILE_CHANGED",()->evaluate(13,"one",1,old));
    }

    @Test void smallWithdrawalsUsePriorHourBoundaryAndDisjointBaseline(){
        baseline(20);
        history("a","bitcoin","w","other","SETTLED",3600,10);
        history("a","bitcoin","w","other","REJECTED",950,9);
        history("a","bitcoin","w","other","EXPIRED",950,9);
        history("b","bitcoin","w","other","SETTLED",700,8);
        history("a","bitcoin","different","other","SETTLED",700,8);
        history("a","solana","w","other","SETTLED",700,8);
        history("a","bitcoin","w","x","SETTLED",3599,10);
        history("a","bitcoin","w","y","SETTLED",2000,9);
        var pin=evaluate(10,"one",1,null);
        history("a","bitcoin","w","z","PENDING",1000,8);
        blocked("ANOMALY_SMALL_SERIES",()->evaluate(10,"one",1,null));
        evaluate(11,"one",1,null);
        assertEquals(pin,evaluate(10,"one",1,pin));
        history("a","bitcoin","w","t","SETTLED",800,10);
        blocked("ANOMALY_SMALL_SERIES",()->evaluate(10,"one",1,pin));
        evaluate(20,"one",1,pin);
    }

    @Test void noSmallSeriesWithoutSufficientOlderBaseline(){
        profile(false);
        for(int i=0;i<4;i++)history("a","bitcoin","w","other","SETTLED",8000+i,20);
        for(int i=0;i<3;i++)history("a","bitcoin","w","x","SETTLED",1000+i,9);
        evaluate(10,"one",1,null);
    }
}
