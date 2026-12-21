package studio.custody.core;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import studio.custody.CustodyApplication;
import studio.custody.security.*;
import studio.custody.vault.*;

/** Local-only, test-classpath demonstration. This fixture cannot sign or dispatch financial commands. */
public final class DemoApplication {
    private static final String ISSUER="https://demo.invalid", AUDIENCE="demo-custody";
    private static String secret(){
        String secret=System.getenv("CUSTODY_DEMO_SECRET");
        if(!"true".equals(System.getenv("CUSTODY_DEMO")) || secret==null || !secret.matches("[0-9a-fA-F]{64}"))
            throw new IllegalStateException("Local demo requires explicit opt-in and an ephemeral key");
        return secret;
    }

    public static void main(String[] ignored){
        secret();
        new SpringApplication(CustodyApplication.class,Fixtures.class).run(
            "--spring.profiles.active=test,demo","--server.address=127.0.0.1","--server.port=18181",
            "--spring.datasource.url=jdbc:h2:mem:demo;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa","--spring.datasource.password=",
            "--spring.flyway.enabled=true","--spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration,org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration",
            "--custody.demo=true","--custody.approval-source=ripple","--custody.dispatch.enabled=false","--custody.bridge.enabled=false",
            "--custody.siem.enabled=false","--custody.books.enabled=true","--custody.books.four-way=true","--custody.identity.registry=false",
            "--custody.signature.jws.enabled=false","--custody.security.issuer="+ISSUER,
            "--custody.security.audience="+AUDIENCE,"--custody.reconcile.enabled=true",
            "--custody.reconcile.initial-delay-ms=86400000");
    }

    @TestConfiguration(proxyBeanMethods=false)
    @Profile("demo")
    static class Fixtures {
        private final String key=secret();
        @Bean JwtDecoder localIdentity(){
            return token->{
                String[] parts=token.split("[.]",-1);
                if(parts.length<3 || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),parts[0].getBytes(StandardCharsets.UTF_8))
                    || !Set.of("atlas","orion").contains(parts[1]) || !Set.of("maker","risk","checker1","checker2").contains(parts[2]))
                    throw new JwtException("Unknown demo identity");
                String firm=parts[1], user=parts[2];
                boolean checker=user.startsWith("checker");
                if(parts.length!=(checker?4:3))throw new JwtException("Missing demo proof");
                Instant now=Instant.now();
                var jwt=Jwt.withTokenValue("demo-identity").header("typ","JWT").issuer(ISSUER)
                    .audience(List.of(AUDIENCE)).subject("demo-"+user).issuedAt(now).expiresAt(now.plusSeconds(60))
                    .claim("jti","local-"+firm+"-"+user).claim("firm",firm).claim("role",checker?"checker":user).claim("person","person-"+user);
                if(checker)jwt.claim("digest",parts[3]).claim("mfa_at",now.getEpochSecond());
                return jwt.build();
            };
        }
        private static boolean member(Actor actor){
            if(!Set.of("atlas","orion").contains(actor.firm()))return false;
            return Set.of("maker","risk","checker1","checker2").stream().anyMatch(user->
                ("demo-"+user).equals(actor.actor()) && ("person-"+user).equals(actor.person())
                && (user.startsWith("checker")?"checker":user).equals(actor.role()));
        }
        @Bean DispatchAuthority activeDemoActor(){return Fixtures::member;}
        @Bean LiveAuthority localMembership(){
            return (actor,jti)->member(actor) && ("local-"+actor.firm()+"-"+actor.actor().substring(5)).equals(jti);
        }
        @Bean SignatureVerifier localSignatures(){
            return request->{
                if(!request.query().isEmpty() || !request.signature().matches("(atlas|orion)[.](maker|risk|checker1|checker2)[.][0-9a-f]{64}"))return null;
                String[] parts=request.signature().split("[.]");
                String identity=parts[0]+"."+parts[1];
                try {
                    Mac mac=Mac.getInstance("HmacSHA256");
                    mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
                    mac.update((identity+"\n"+request.method()+"\n"+request.rawPath()+"\n"+request.idempotencyKey()+"\n")
                        .getBytes(StandardCharsets.UTF_8));
                    return MessageDigest.isEqual(mac.doFinal(request.body()),HexFormat.of().parseHex(parts[2]))
                        ?new Signer(parts[0],"demo-"+parts[1]):null;
                } catch(GeneralSecurityException failure){throw new IllegalStateException(failure);}
            };
        }
        @Bean PolicyReader demoPolicy(org.springframework.jdbc.core.JdbcTemplate db){
            return c->{
                String state=db.queryForObject("select state from operation where firm=? and id=? and digest=?",
                    String.class,c.firm(),c.id(),c.digest());
                String phase=switch(state){
                    case "READY" -> "NOT_SUBMITTED";
                    case "ACTIVE","SETTLED" -> "EXECUTED";
                    case "REJECTED","EXPIRED" -> state;
                    default -> "OPEN";
                };
                if("OPEN".equals(phase))return new DemoPolicyReader().current(c);
                return new PolicyReader.Snapshot(c,"Demo",phase,Instant.now().getEpochSecond(),List.of());
            };
        }
        @Bean VaultPort localPort(org.springframework.jdbc.core.JdbcTemplate db){return new LocalVault(new LocalVault(null,db),db);}
        @Bean Data sampleData(Ledger ledger){return new Data(ledger,"atlas");}
        @Bean ApplicationRunner populate(Data data){
            return ignored->data.l.tx.executeWithoutResult(tx->{data.seed();new Data(data.l,"orion").seed();});
        }
    }

    private record LocalVault(VaultPort online,org.springframework.jdbc.core.JdbcTemplate db) implements VaultPort,AssetIntentPort {
        public VaultPort hot(String firm,String network){return Set.of("atlas","orion").contains(firm)?online:null;}
        public AssetIntentPort assetIntents(){return this;}
        public Balance balance(String f,String w,String n){
            return db.queryForObject("select units,balance_version from operation where firm=? and id=? and network=?",
                (r,i)->new Balance(f,w,n,r.getBigDecimal(1).toBigIntegerExact(),r.getLong(2),Instant.now().getEpochSecond()),f,w,n);
        }
        public Quote quote(String f,String w,String n,String alias,BigInteger amount){
            return new Quote(f,w,n,alias,amount,"demo-"+w,1,BigInteger.ONE,Instant.now().getEpochSecond()+60);
        }
        public Result createWallet(Command c){throw new UnsupportedOperationException();}
        public Result submit(Command c){throw new UnsupportedOperationException();}
        public Result status(Command c){return null;}
        public Receipt create(Command c){throw new UnsupportedOperationException();}
        public Receipt lookup(Command c){return null;}
    }

    static final class Data {
        final Ledger l;
        final long now;
        private static final List<String> MODES=List.of("cold","hot");
        private static final List<String> NETWORKS=List.of("bitcoin","ethereum","solana","avalanche-c","cardano","litecoin","dogecoin");
        private static final int[] PRECISION={8,18,9,18,6,8,8};
        private static final String[][] HOLDINGS={
            {"723.54","86.24732","309.502"}, {"9862.5","2140.342","4882.12"},
            {"78315.125","12042.42","28739.832"}, {"162300.621","46822.05","84502.12"},
            {"6485120.47","312451.72","2425736.35"}, {"15738.21","3020.506","8374.48"},
            {"16532301.2","3195721.53","8025453.04"}};
        private static final String[] QUANTITIES={"0.387","3.652","47.1","168.5","4581.48","48.378","31270"};
        private static final String[] ANOMALIES={"ANOMALY_AMOUNT","ANOMALY_SPLIT","ANOMALY_DESTINATION",
            "ANOMALY_DRIFT","ANOMALY_ACTOR_RATE","ANOMALY_DEVIATION","ANOMALY_SMALL_SERIES"};
        final String firm;
        Data(Ledger ledger,String firm){l=ledger;this.firm=firm;now=l.now();}
        String id(String key){return Ledger.hash("demo/"+firm+"/"+key).substring(0,32);}
        String domain(String mode){
            return UUID.nameUUIDFromBytes((firm+"/"+mode).getBytes(StandardCharsets.UTF_8)).toString();
        }
        BigInteger units(int i,String number){return new BigDecimal(number).movePointRight(PRECISION[i]).toBigIntegerExact();}
        void control(String n,String mode,String asset,boolean enabled){
            l.db.update("insert into asset_control values(?,?,?,?,?,1,?,?)",firm,n,mode,asset,domain(mode),enabled,now);
        }
        String target(String mode){return mode.equals("hot")?"Ana rezerv":"Likidite havuzu";}
        void seed(){
            l.db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection->{
                if(!"jdbc:h2:mem:demo".equals(connection.getMetaData().getURL()))
                    throw new IllegalStateException("Demo data requires a temporary H2 database");
                return null;
            });
            l.db.update("insert into tenant(firm) values(?)",firm);
            for(String user:List.of("maker","risk","checker1","checker2"))
                l.db.update("insert into platform_identity values(?,?,?,?,?)",firm,"demo-"+user,"person-"+user,
                    user.startsWith("checker")?"checker":user,now+86400);
            for(String mode:MODES)l.db.update("insert into vault_domain values(?,?,?)",domain(mode),firm,mode);
            var day=java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1);
            for(int i=0;i<NETWORKS.size();i++){
                String n=NETWORKS.get(i);
                for(String mode:MODES){
                    String table=mode.equals("cold")?"policy":"hot_policy";
                    l.db.update("insert into "+table+" values(?,?,?,?,?,30,1)",firm,n,target(mode),
                        units(i,HOLDINGS[i][1]),units(i,HOLDINGS[i][0]));
                    control(n,mode,Ledger.NETWORKS.get(n),true);
                }
                l.db.update("insert into risk_profile values(?,?,1,50,20,20,10,51,false)",firm,n);
                long tip=new long[]{938274,24391230,395674812,78014305,12908456,3056729,5948345}[i];
                long lag=i==2?3:i==5?14:0;
                l.db.update("insert into node_snapshot values(?,?,?,?,false,?,5,90)",firm,n,tip-lag,tip,now);
                for(int j=0;j<3;j++){
                    String mode=j==1?"hot":"cold",wid=id("wallet-"+i+"-"+j);
                    storeOperation(wid,"wallet",n,mode,wid,"ACTIVE",BigInteger.ZERO,BigInteger.ZERO,
                        now-86400L*(95-i*5-j),l.json.createObjectNode().put("mode",mode));
                    BigInteger total=units(i,HOLDINGS[i][j]).divide(BigInteger.valueOf(firm.equals("atlas")?1:2));
                    l.db.update("insert into book_scope values(?,?,?,14)",wid,day,total);
                    l.db.update("insert into custody_close_required values(?,?)",wid,day);
                    l.db.update("insert into book_close values(?,?,?,0,14,?)",wid,day,total,Ledger.hash(wid+"ledger"));
                    l.db.update("insert into provider_close values(?,?,?,14,?)",wid,day,total,Ledger.hash(wid+"provider"));
                    for(String source:List.of("PLATFORM","CHAIN")){
                        BigInteger observed=i==4 && j==0 && source.equals("CHAIN")?total.add(BigInteger.ONE):total;
                        l.db.update("insert into custody_close values(?,?,?,14,?,?)",wid,day,source,observed,Ledger.hash(wid+source));
                    }
                    new DailyBooks(l).run(new Actor(firm,"books","risk","system"),wid);
                    l.db.update("update operation set balance_version=15,units=?,balance_observed=? where id=?",
                        units(i,HOLDINGS[i][j]).divide(BigInteger.valueOf(firm.equals("atlas")?1:2)),now,wid);
                }
                for(int j=0;j<3;j++){
                    String wid=id("wallet-"+i+"-"+j);
                    l.db.update("insert into rebalance_route values(?,?,?,?,1)",firm,wid,id("wallet-"+i+"-"+(j==1?0:1)),"demo-"+wid);
                }
            }
            for(String mode:MODES){
                for(String asset:List.of("TEST","USDC","USDT"))control("ethereum",mode,asset,false);
                control("ethereum",mode,"DAI",true);
            }
            for(int j=48;j>=0;j--)transfer(j);
            for(String name:List.of("Ripple","RabbitMQ","Kafka","GAS","Yedek","PostgreSQL")){
                String metric=switch(name){case "GAS"->"Ethereum";case "Yedek"->"Son kopya yaşı";case "RabbitMQ"->"Kuyruk";default->"Gecikme";};
                String unit=switch(name){case "GAS"->"ETH";case "Yedek"->"dk";case "RabbitMQ"->"olay";default->"ms";};
                l.db.update("insert into system_observation values(?,?,?,?,?,'OK',?,60)",firm,name,metric,2,unit,now);
            }
            l.db.update("insert into chain_observation values(?,?,?,938250,25,'FINAL',?)",firm,id("transfer-0"),Ledger.hash(firm+"test-transaction"),now);
            intent("ethereum","hot","LINK","ADD","PENDING",now-150);
            intent("solana","cold","JUP","REMOVE","REJECTED",now-4050);
            intent("ethereum","cold","UNI","ADD","ACCEPTED",now-8600);
            event("REVIEW_LEDGER",id("wallet-5-1"),"NODE_UNSYNCED",now-203,true,false);
            event("BOOK_BREAK",id("wallet-4-0"),"BALANCE_UNVERIFIED",now-492,true,false);
            event("REFRESH_BALANCE",id("wallet-2-1"),null,now-21,false,false);
        }
        void transfer(int j){
            int i=j%7,k=(j+1)%3;
            String mode=k==1?"hot":"cold",wid=id("wallet-"+i+"-"+k),tid=id("transfer-"+j);
            long created=now-34-(j<9?j*73L:86400L*(j<13?1:j<21?2:j<24?3:j<31?4:j<35?5:j<43?6:7+(j-43)*3)+j*17L);
            String state=switch(j){
                case 1,5 -> "PENDING"; case 3 -> "READY"; case 4,30 -> "UNKNOWN";
                case 2,7,12,19,23,26,34 -> "REJECTED"; case 20 -> "EXPIRED"; default -> "SETTLED";
            };
            BigInteger amount=units(i,QUANTITIES[i]).multiply(BigInteger.valueOf(1+j%11));
            BigInteger fee=units(i,"0.0001");
            storeOperation(tid,"transfer",NETWORKS.get(i),mode,wid,state,amount,fee,created,
                l.json.createObjectNode().put("wallet",wid).put("mode",mode).put("amount",amount.toString())
                    .put("fee",fee.toString()).put("destination",target(mode)).put("address","fixture-"+i)
                    .put("revision",1).put("riskProfile","default-v1"));
            if(Set.of("SETTLED","UNKNOWN").contains(state))
                l.db.update("update operation set dispatched=?,baseline=14,retry_at=? where id=?",created+10,now+600,tid);
            if("REJECTED".equals(state)){
                int reason=List.of(2,7,12,19,23,26,34).indexOf(j);
                event("ANOMALY",tid,ANOMALIES[reason],created+8,true,reason>=5);
            }else{
                event(state,tid,null,created+12,false,false);
                if("UNKNOWN".equals(state))alert("unknown/"+tid,"UNKNOWN_TIMEOUT",tid,created+20,false);
            }
        }
        void intent(String n,String mode,String asset,String action,String state,long created){
            boolean remove=action.equals("REMOVE");
            control(n,mode,asset,remove);
            String oid=id("intent-"+asset);
            storeOperation(oid,"asset",n,mode,asset,state,BigInteger.ZERO,BigInteger.ZERO,created,
                l.json.createObjectNode().put("mode",mode).put("asset",asset).put("action",action)
                    .put("domain",domain(mode)).put("revision",1));
            l.db.update("insert into asset_change(operation_id,firm,network,wallet_mode,asset,domain_id,revision,action) values(?,?,?,?,?,?,1,?)",
                oid,firm,n,mode,asset,domain(mode),action);
            if("ACCEPTED".equals(state))
                l.db.update("insert into intent_receipt values(?,?,?)",oid,
                    UUID.fromString(oid.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})","$1-$2-$3-$4-$5")).toString(),created+30);
            event("CREATED",oid,l.get(firm,oid,"asset").digest(),created,false,false);
        }
        void storeOperation(String id,String kind,String n,String mode,String wallet,String state,BigInteger amount,
                    BigInteger fee,long created,ObjectNode fields){
            String raw=fields.put("id",id).put("firm",firm).put("network",n).put("maker",firm+"-ops")
                .put("person","operator-1").put("created",created).put("policyRevision",1).put("platformRevision",1)
                .put("policy",kind.equals("asset")?"asset-intent-1":"proxy-5").toString();
            l.db.update("""
                insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,wallet_mode)
                values(?,?,?,?,?,?,'operator-1',?,?,?,?,?,?,?)
                """,id,firm,kind,n,wallet,firm+"-ops",state,amount,fee,Ledger.hash(raw),raw,created,mode);
            l.get(firm,id,kind);
        }
        void event(String code,String ref,String reason,long at,boolean notify,boolean seen){
            l.db.update("insert into audit_event(firm,actor,action_code,ref,reason,ts) values(?,?,?,?,?,?)",
                firm,code.equals("ANOMALY")?"risk-engine":firm+"-ops",code,ref,reason,at);
            if(notify){
                Long seq=l.db.queryForObject("select max(seq) from audit_event where firm=? and ref=? and action_code=?",Long.class,firm,ref,code);
                alert("audit/"+seq,code,ref,at,seen);
            }
        }
        void alert(String source,String code,String ref,long at,boolean seen){
            l.db.update("insert into ops_alert(id,source_key,firm,code,ref,created,logged_at,acked_at) values(?,?,?,?,?,?,?,?)",
                id(source),source,firm,code,ref,at,at,seen?at+45:null);
        }
        @Scheduled(initialDelay=10000,fixedDelay=10000)
        public void refresh(){
            long at=l.now();
            l.tx.executeWithoutResult(tx->{
                l.db.update("update operation set balance_observed=? where firm in ('atlas','orion') and kind='wallet'",at);
                l.db.update("update system_observation set observed_at=?",at);
                l.db.update("update chain_observation set observed_at=?",at);
                l.db.update("update node_snapshot set observed_at=? where firm in ('atlas','orion')",at);
                l.db.update("update asset_control set clearance_at=? where firm in ('atlas','orion')",at);
            });
        }
    }
}
