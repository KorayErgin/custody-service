package studio.custody.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.file.*;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import studio.custody.security.Actor;
import static org.junit.jupiter.api.Assertions.*;

/** Invoked explicitly by ops/verify-recovery.sh. Two test JVMs, two distinct databases. */
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/${DRILL_DB}",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.bridge.enabled=false"})
@Import(RecoveryDrill.Setup.class)
class RecoveryDrill {
    static final Actor MAKER=new Actor("drill","maker","maker","person0");
    static final Path RECEIPT=Path.of(System.getenv("DRILL_RECEIPT"));
    static class DurableProvider extends ReservationIT.Provider {
        @Override public Result submit(Command c){
            assertEquals("postgres",System.getenv("DRILL_DB"));
            try {
                Files.writeString(RECEIPT,c.id()+" "+c.digest(),StandardOpenOption.CREATE_NEW);
            }catch(IOException e){throw new UncheckedIOException(e);}
            return super.submit(c);
        }
        @Override public Result status(Command c){
            assertEquals("restored",System.getenv("DRILL_DB"));
            try{assertEquals(c.id()+" "+c.digest(),Files.readString(RECEIPT));}
            catch(IOException e){throw new UncheckedIOException(e);}
            return new Result(c,"SETTLED",2L);
        }
    }
    @TestConfiguration static class Setup {
        @Bean @Primary Clock fixedClock(){return Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"),ZoneOffset.UTC);}
        @Bean DurableProvider provider(){return new DurableProvider();}
        @Bean DispatchAuthority roles(){return a->true;}
    }
    @Autowired Ledger ledger;
    @Autowired Dispatcher worker;
    @Autowired DurableProvider provider;

    @Test void prepare(){
        assertEquals("postgres",System.getenv("DRILL_DB"));
        ledger.db.update("insert into tenant(firm) values('drill')");
        ledger.db.update("insert into policy values('drill','bitcoin','cold',100,1000,5,1)");
        var body=ledger.json.createObjectNode().put("network","bitcoin");
        String wallet=ledger.write(MAKER,"wallet-drill","wallet",body,()->ledger.prepare(MAKER,body,false)).path("id").asText();
        worker.process(ledger.get("drill",wallet,"wallet"));
        var transfer=body.deepCopy().put("wallet",wallet).put("amount_atomic","60").put("destination","cold");
        String id=ledger.write(MAKER,"transfer-drill","transfer",transfer,()->ledger.prepare(MAKER,transfer,true)).path("id").asText();
        String digest=ledger.get("drill",id,"transfer").digest();
        for(int i=1;i<=2;i++){
            var actor=new Actor("drill","checker"+i,"checker","person"+i);
            var choice=ledger.json.createObjectNode().put("digest",digest).put("decision","approve");
            ledger.write(actor,"approve-drill-"+i,"decision/"+id,choice,()->()->ledger.decide(actor,id,digest,"approve"));
        }
        var op=ledger.get("drill",id,"transfer");
        assertThrows(RuntimeException.class,()->worker.process(op));
        assertEquals(1,provider.attempts.get(id).get());
        assertEquals("UNKNOWN",ledger.get("drill",id,"transfer").state());
    }
    @Test void reconcile() throws IOException {
        assertEquals("restored",System.getenv("DRILL_DB"));
        String id=Files.readString(RECEIPT).split(" ")[0];
        var op=ledger.get("drill",id,"transfer");
        assertEquals("UNKNOWN",op.state());
        worker.process(op);
        assertEquals("SETTLED",ledger.get("drill",id,"transfer").state());
        assertTrue(provider.attempts.isEmpty());
        provider.confirmed.add(op.wallet());
        var remaining=ledger.tx.execute(s->{
            ledger.lock("drill");
            return ledger.available(ledger.get("drill",op.wallet(),"wallet"),
                provider.balance("drill",op.wallet(),op.network()));
        });
        assertEquals(BigInteger.valueOf(39),remaining);
    }
}
