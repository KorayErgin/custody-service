package studio.custody.core;

import java.net.http.HttpTimeoutException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:siem;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "custody.alerts.poll-ms=3600000"})
@ActiveProfiles("test")
class SiemDeliveryTest {
    static final String ID="f".repeat(32);
    @Autowired Ledger l;
    @Autowired ApplicationContext context;

    @BeforeEach void seed(){
        l.db.update("delete from siem_delivery");
        l.db.update("delete from ops_alert");
        l.db.update("""
            insert into ops_alert(id,source_key,firm,code,ref,created,acked_at,logged_at)
            values(?,'internal','private','FROZEN','sensitive',1,2,3)
            """,ID);
    }

    @Test void fixedTargetAndBoundAck() throws Exception {
        assertTrue(context.getBeansOfType(SiemDelivery.class).isEmpty());
        for(var value:List.of("http://local.invalid","https://user@local.invalid/a",
                "https://local.invalid/a?token=1","https://local.invalid/a#fragment"))
            assertThrows(IllegalArgumentException.class,()->SiemConfiguration.endpoint(value));
        var url=SiemConfiguration.endpoint("https://local.invalid/alerts");
        var alert=new SiemDelivery.Alert(ID,"FROZEN",1);
        var request=SiemConfiguration.request(url,alert);
        assertEquals(List.of(ID),request.headers().allValues("Idempotency-Key"));
        assertEquals(url,request.uri());
        assertTrue(SiemConfiguration.confirmed(204,List.of(ID),ID,true));
        assertFalse(SiemConfiguration.confirmed(204,List.of(ID),ID,false));
        assertFalse(SiemConfiguration.confirmed(200,List.of("other"),ID,true));
        assertFalse(SiemConfiguration.confirmed(202,List.of(ID),ID,true));
        assertFalse(SiemConfiguration.confirmed(200,List.of(ID,ID),ID,true));
    }

    @Test void retriesWithSameKeyAndRedactsTransportFailure(){
        var count=new AtomicInteger();
        SiemDelivery.Transport fake=alert->{
            assertEquals(new SiemDelivery.Alert(ID,"FROZEN",1),alert);
            return switch(count.incrementAndGet()){
                case 1 -> throw new HttpTimeoutException("SENSITIVE");
                case 2 -> false;
                default -> true;
            };
        };
        var worker=new SiemDelivery(l,fake);
        long start=l.now();
        assertTrue(worker.deliverOne());
        assertFalse(worker.deliverOne());
        assertEquals("TIMEOUT",l.db.queryForObject("select last_error from siem_delivery",String.class));
        assertTrue(l.db.queryForObject("select retry_at from siem_delivery",Long.class)>=start+5);
        l.db.update("update siem_delivery set retry_at=0");
        assertTrue(worker.deliverOne());
        assertEquals("NO_ACK",l.db.queryForObject("select last_error from siem_delivery",String.class));
        assertTrue(l.db.queryForObject("select retry_at from siem_delivery",Long.class)>=start+10);
        l.db.update("update siem_delivery set retry_at=0");
        new SiemDelivery(l,fake).poll();
        assertFalse(worker.deliverOne());
        assertEquals(3,count.get());
        assertEquals(1,l.db.queryForObject("select count(*) from siem_delivery where delivered_at is not null and last_error is null",Integer.class));
    }

    @Test void staleOwnerCannotUndoConfirmedDelivery() throws Exception {
        var started=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var old=new SiemDelivery(l,a->{started.countDown();release.await(10,TimeUnit.SECONDS);return false;});
        var fresh=new SiemDelivery(l,a->true);
        try(var pool=Executors.newSingleThreadExecutor()){
            var call=pool.submit(old::deliverOne);
            assertTrue(started.await(5,TimeUnit.SECONDS));
            assertFalse(fresh.deliverOne());
            l.db.update("update siem_delivery set retry_at=0");
            assertTrue(fresh.deliverOne());
            release.countDown();
            assertTrue(call.get(5,TimeUnit.SECONDS));
            assertEquals(1,l.db.queryForObject("""
                select count(*) from siem_delivery where attempts=2 and delivered_at is not null and last_error is null
                """,Integer.class));
        }finally {release.countDown();}
    }
}
