package studio.custody.core;

import java.math.BigInteger;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** Offline analysis of independent, pre-decision snapshots. No application context or live ports. */
class CalibrationDrill {
    private static final String HEADER="label,network,limit,gross,history";
    private static final Set<String> REASONS=Set.of("ANOMALY_ACTOR_RATE","ANOMALY_SPLIT","ANOMALY_AMOUNT",
        "ANOMALY_DEVIATION","ANOMALY_DRIFT","ANOMALY_SMALL_SERIES");

    private static void valid(boolean ok){
        if(!ok)throw new IllegalArgumentException("Invalid calibration snapshot");
    }
    private static BigInteger units(String raw){
        valid(raw.matches("[1-9][0-9]{0,34}"));
        var n=new BigInteger(raw);
        valid(n.compareTo(BigInteger.TWO)>=0);
        return n;
    }

    private static String evaluate(Ledger l,String[] fields){
        String network=fields[1];
        valid(Ledger.NETWORKS.containsKey(network));
        BigInteger limit=units(fields[2]),gross=units(fields[3]);
        valid(gross.compareTo(limit)<=0);
        return l.tx.execute(tx->{
            tx.setRollbackOnly();
            l.lock("fixture");
            l.db.update("insert into policy values('fixture',?,'cold',?,?,100,1)",network,limit,limit);
            l.db.update("insert into risk_profile values('fixture',?,1,5,3,5,3,9,false)",network);
            int i=0;
            long previous=2592001;
            if(!fields[4].isEmpty())for(String item:fields[4].split("\\|",-1)){
                var h=item.split(":",-1);
                valid(h.length==3 && h[0].matches("[1-9][0-9]{0,6}") && h[2].matches("[01]") && ++i<=512);
                long age=Long.parseLong(h[0]);
                valid(age<=previous);
                previous=age;
                String maker=h[2].equals("1")?"maker":"other";
                l.db.update("""
                    insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,dispatched)
                    values(?,'fixture','transfer',?,'wallet',?,?,'SETTLED',?,1,?,'{}',?,?)
                    ""","%032x".formatted(i),network,maker,maker,units(h[1]).subtract(BigInteger.ONE),
                    "0".repeat(64),l.now()-age,l.now()-age);
            }
            try {
                BehaviorRisk.check(l,"fixture",network,"wallet","maker",gross,"");
                return "ACCEPT";
            } catch(ResponseStatusException e){
                if(e.getStatusCode().value()!=409 || !REASONS.contains(e.getReason()))throw e;
                return e.getReason();
            }
        });
    }

    private static List<String> synthetic(){
        String base="9000:10:1|8500:10:1|8000:10:1|7500:10:1|7000:10:1|6500:10:1|6000:10:1|5500:10:1|5000:10:1";
        return List.of(HEADER,
            "normal,bitcoin,100,10,"+base,
            "normal,bitcoin,100,13,"+base,
            "anomaly,bitcoin,100,51,"+base,
            "anomaly,bitcoin,100,14,"+base,
            "anomaly,bitcoin,100,13,"+base+"|4400:13:1|4300:13:1|4200:13:1|4100:13:1",
            "anomaly,bitcoin,100,4,"+base+"|900:4:0|800:4:0|700:4:0",
            "anomaly,bitcoin,100,40,50:35:0|30:35:1",
            "anomaly,bitcoin,100,5,50:5:1|40:5:1|30:5:1|20:5:1|10:5:1",
            // Deliberate false positive and cold-start miss test the denominators.
            "normal,bitcoin,100,51,"+base,
            "anomaly,bitcoin,100,51,");
    }

    private static final long SEED=20261221L;
    private static final List<String> CHAINS=List.of("bitcoin","dogecoin","ethereum","avalanche-c",
        "solana","litecoin","cardano");

    private static final class Counts {
        int tp,tn,fp,fn;
        void record(boolean anomaly,boolean denied){
            if(anomaly){if(denied)tp++;else fn++;}
            else {if(denied)fp++;else tn++;}
        }
        String rate(int value,int total){
            return total==0?"NA":String.format(Locale.ROOT,"%.4f",(double)value/total);
        }
        String summary(){
            return "n="+(tp+tn+fp+fn)+" TP="+tp+" TN="+tn+" FP="+fp+" FN="+fn+
                " FPR="+rate(fp,fp+tn)+" FNR="+rate(fn,fn+tp);
        }
    }

    private static void scenario(Ledger l,Counts counts,String network,int gross,String history,
                                 boolean anomaly,String expected){
        var fields=new String[]{anomaly?"anomaly":"normal",network,"10000",Integer.toString(gross),history};
        String actual=evaluate(l,fields);
        assertEquals(expected,actual,network);
        counts.record(anomaly,!actual.equals("ACCEPT"));
    }

    private static void historyBoundary(Ledger l){
        assertEquals(Set.copyOf(CHAINS),Ledger.NETWORKS.keySet());
        var runs=new ArrayList<String>();
        for(String network:CHAINS){
            var random=new Random(SEED+network.hashCode());
            var shortHistory=new Counts();
            var ready=new Counts();
            for(int i=0;i<4;i++){
                int center=100+random.nextInt(900);
                var rows=new StringJoiner("|");
                for(int k=8;k>=1;k--){
                    rows.add((4000+k*600+random.nextInt(100))+":"+center+":"+random.nextInt(2));
                }
                String eight=rows.toString();
                String nine="2591999:"+center+":1|"+eight;
                String expired="2592000:"+center+":1|"+eight;
                int spike=5*center+1;
                scenario(l,shortHistory,network,center,eight,false,"ACCEPT");
                scenario(l,shortHistory,network,spike,expired,true,"ACCEPT");
                scenario(l,shortHistory,network,center,"50:5:1|40:5:1|30:5:1|20:5:1|10:5:1",
                    true,"ANOMALY_ACTOR_RATE");
                scenario(l,ready,network,center+3,nine,false,"ACCEPT");
                scenario(l,ready,network,spike,nine,true,"ANOMALY_AMOUNT");
                // Same observable input as a legitimate, independently approved large movement.
                scenario(l,ready,network,spike,nine,false,"ANOMALY_AMOUNT");
            }
            assertEquals(4,shortHistory.fn);
            assertEquals(4,ready.fp);
            assertEquals(0,ready.fn);
            runs.add("PASS network="+network+" seed="+SEED+" insufficient["+shortHistory.summary()+
                "] sufficient["+ready.summary()+"]");
        }
        assertEquals(0,l.db.queryForObject("select count(*) from operation",Integer.class));
        runs.forEach(System.out::println);
    }

    @Test void measure() throws Exception {
        String source=System.getenv("CUSTODY_CALIBRATION_INPUT");
        List<String> rows;
        if(source==null)rows=synthetic();
        else {
            Path file=Path.of(source);
            valid(file.isAbsolute() && Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) && Files.size(file)<=4_194_304);
            rows=Files.readAllLines(file);
        }
        valid(!rows.isEmpty() && HEADER.equals(rows.getFirst()) && rows.size()<=10001);
        var ds=new SingleConnectionDataSource("jdbc:h2:mem:calibration;MODE=PostgreSQL","sa","",true);
        int tp=0,tn=0,fp=0,fn=0;
        var reasons=new TreeMap<String,Integer>();
        var groups=new TreeMap<String,Counts>();
        try {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__proxy.sql"),
                new ClassPathResource("db/migration/V8__alerts.sql"),
                new ClassPathResource("db/migration/V11__assurance.sql")).execute(ds);
            var l=new Ledger(new JdbcTemplate(ds),new TransactionTemplate(new DataSourceTransactionManager(ds)),
                null,Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"),ZoneOffset.UTC),null,null);
            l.booksEnabled=true;
            l.db.update("insert into tenant(firm) values('fixture')");
            for(int row=1;row<rows.size();row++){
                var fields=rows.get(row).split(",",-1);
                valid(fields.length==5 && Set.of("normal","anomaly").contains(fields[0]));
                String result=evaluate(l,fields);
                reasons.merge(result,1,Integer::sum);
                boolean denied=!"ACCEPT".equals(result);
                if(source!=null){
                    long samples=Arrays.stream(fields[4].split("\\|"))
                        .filter(h->!h.isEmpty() && Long.parseLong(h.substring(0,h.indexOf(':')))<2592000).count();
                    String group=fields[1]+" history="+(samples>=9?"sufficient":"insufficient");
                    groups.computeIfAbsent(group,k->new Counts()).record(fields[0].equals("anomaly"),denied);
                }
                if(fields[0].equals("anomaly")){if(denied)tp++;else fn++;}
                else {if(denied)fp++;else tn++;}
            }
            valid(tp+fn>0 && tn+fp>0);
            assertEquals(0,l.db.queryForObject("select count(*) from operation",Integer.class));
            if(source==null){
                assertEquals(List.of(6,2,1,1),List.of(tp,tn,fp,fn));
                assertTrue(reasons.keySet().containsAll(REASONS));
                historyBoundary(l);
                assertThrows(IllegalArgumentException.class,()->evaluate(l,new String[]{"normal","bitcoin","100","10","2:5:1|5:7:1"}));
            }
        } finally {ds.destroy();}
        System.out.printf(Locale.ROOT,"%s calibration n=%d TP=%d TN=%d FP=%d FN=%d FPR=%.4f FNR=%.4f TNR=%.4f TPR=%.4f%n",
            source==null?"PASS synthetic":"MEASURE supplied",rows.size()-1,tp,tn,fp,fn,
            (double)fp/(fp+tn),(double)fn/(fn+tp),(double)tn/(tn+fp),(double)tp/(tp+fn));
        System.out.println("Decision counts "+reasons);
        groups.forEach((group,c)->System.out.println("MEASURE network="+group+" "+c.summary()));
    }
}
