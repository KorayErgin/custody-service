package studio.custody.core;

import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.reconcile.enabled=false","custody.bridge.enabled=false",
    "custody.siem.enabled=false","custody.books.enabled=true"})
@Import(ReservationIT.Setup.class)
class CapacityDrill {
    @Autowired Ledger ledger;
    @Autowired Dispatcher dispatcher;
    private record Wallet(Actor actor,String id){}
    private record Sample(int wallet,String key,String result,long nanos,long heap){}
    private static final int CLIENTS=8, WALLETS=16;
    private static final long MIB=1024L*1024;

    Wallet open(String firm){
        var actor=new Actor(firm,"maker","maker","person");
        ledger.db.update("insert into tenant(firm) values(?)",firm);
        ledger.db.update("insert into policy values(?,'bitcoin','cold',1000,10000,100,1)",firm);
        ledger.db.update("insert into risk_profile values(?,'bitcoin',1,30,3,5,3,9,false)",firm);
        var body=ledger.json.createObjectNode().put("network","bitcoin");
        String id=ledger.write(actor,"capacity-create-wallet","wallet",body,()->ledger.prepare(actor,body,false))
            .required("id").asText();
        dispatcher.process(ledger.get(firm,id,"wallet"));
        ledger.db.update("insert into book_scope values(?,?,100,1)",id,LocalDate.now(ledger.clock));
        return new Wallet(actor,id);
    }

    Sample request(Wallet w,int index,String key){
        var body=ledger.json.createObjectNode().put("network","bitcoin").put("wallet",w.id)
            .put("destination","cold").put("amount_atomic","9");
        long start=System.nanoTime();
        String result;
        try {
            var response=ledger.write(w.actor,key,"transfer",body,()->ledger.prepare(w.actor,body,true));
            assertEquals("PENDING",response.required("state").asText());
            result=response.required("id").asText();
        } catch(ResponseStatusException e){
            assertEquals(409,e.getStatusCode().value());
            assertEquals("INSUFFICIENT",e.getReason());
            result="denied";
        }
        long nanos=System.nanoTime()-start;
        var runtime=Runtime.getRuntime();
        return new Sample(index,key,result,nanos,runtime.totalMemory()-runtime.freeMemory());
    }

    private static double percentile(long[] sorted,int pct){
        return sorted[(sorted.length*pct+99)/100-1]/1e6;
    }

    double round(ExecutorService pool,int run) throws Exception {
        var wallets=new ArrayList<Wallet>();
        for(int i=0;i<WALLETS;i++)wallets.add(open("capacity-"+run+"-"+i));
        var ready=new CountDownLatch(CLIENTS);
        var start=new CountDownLatch(1);
        var jobs=new ArrayList<Future<List<Sample>>>();
        for(int i=0;i<CLIENTS;i++){
            int lane=i;
            jobs.add(pool.submit(()->{
                var samples=new ArrayList<Sample>();
                ready.countDown();
                assertTrue(start.await(10,TimeUnit.SECONDS));
                for(int j=lane/2;j<WALLETS;j+=CLIENTS/2){
                    var w=wallets.get(j);
                    samples.add(request(w,j,"capacity-shared-key"));
                    for(int k=0;k<6;k++)samples.add(request(w,j,"capacity-request-"+lane+"-"+k));
                }
                return samples;
            }));
        }
        assertTrue(ready.await(10,TimeUnit.SECONDS));
        long t0=System.nanoTime();
        start.countDown();
        var samples=new ArrayList<Sample>();
        for(var job:jobs)samples.addAll(job.get(45,TimeUnit.SECONDS));
        double duration=(System.nanoTime()-t0)/1e9;
        assertEquals(WALLETS*14,samples.size());
        var csv=new StringBuilder("wallet,key,outcome,nanos,heapBytes\n");
        for(var s:samples)csv.append(s.wallet).append(',').append(s.key).append(',')
            .append(s.result.equals("denied")?"denied":"accepted").append(',').append(s.nanos)
            .append(',').append(s.heap).append('\n');
        Files.writeString(Path.of("target","capacity-"+run+".csv"),csv.toString());
        for(int i=0;i<WALLETS;i++){
            int index=i;
            var rows=samples.stream().filter(s->s.wallet==index).toList();
            var shared=rows.stream().filter(s->s.key.equals("capacity-shared-key")).toList();
            assertEquals(2,shared.size());
            assertNotEquals("denied",shared.getFirst().result);
            assertEquals(shared.getFirst().result,shared.getLast().result);
            assertEquals(3,rows.stream().filter(s->s.result.equals("denied")).count());
            var expected=new HashSet<String>();
            for(var s:rows)if(!s.result.equals("denied"))expected.add(s.result);
            assertEquals(10,expected.size());
            String id=wallets.get(i).id;
            assertEquals(expected,new HashSet<>(ledger.db.queryForList(
                "select id from operation where wallet=? and kind='transfer'",String.class,id)));
            assertEquals(100,ledger.db.queryForObject(
                "select sum(amount+fee) from operation where wallet=? and state='PENDING'",Integer.class,id));
        }
        long[] times=samples.stream().mapToLong(Sample::nanos).sorted().toArray();
        double p95=percentile(times,95),p99=percentile(times,99);
        double heap=samples.stream().mapToLong(Sample::heap).max().orElseThrow()/(double)MIB;
        double rate=times.length/duration;
        String result=String.format(Locale.ROOT,
            "run=%d clients=%d calls=%d unique=160 replay=16 denied=48 errors=0 p50_ms=%.2f p95_ms=%.2f p99_ms=%.2f calls_s=%.2f sampledHeapMiB=%.1f",
            run,CLIENTS,times.length,percentile(times,50),p95,p99,rate,heap);
        if(run>0)assertTrue(p95<=500 && p99<=1000 && rate>=20 && heap<=512,result);
        System.out.println((run==0?"WARMUP ":"PASS capacity ")+result);
        return p95;
    }

    @Test @Timeout(180) void reservationContention() throws Exception {
        try(var pool=Executors.newFixedThreadPool(CLIENTS)){
            round(pool,0);
            double[] p95={round(pool,1),round(pool,2),round(pool,3)};
            Arrays.sort(p95);
            System.out.printf(Locale.ROOT,"PASS capacity median_p95_ms=%.2f spread_ms=%.2f%n",
                p95[1],p95[2]-p95[0]);
        }
    }
}
