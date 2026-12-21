package studio.custody.core;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import studio.custody.security.*;
import studio.custody.vault.VaultPort;
import studio.custody.vault.VaultPort.*;

@Service
public class Ledger {
    public static final Map<String,String> NETWORKS=Map.of("bitcoin","BTC","dogecoin","DOGE",
        "ethereum","ETH","avalanche-c","AVAX","solana","SOL","litecoin","LTC","cardano","ADA");
    record Op(String id,String firm,String kind,String network,String wallet,String maker,String person,
              String state,BigInteger amount,BigInteger fee,String digest,String payload,long created,
              Long baseline,Long requiredVersion,Long balanceVersion,BigInteger units,String walletMode) {
        Command command(){return new Command(firm,id,network,digest,payload);}
        Actor creator(){return new Actor(firm,maker,"maker",person);}
    }
    record Policy(String alias,BigInteger singleLimit,BigInteger dayLimit,int perMinute,long revision){}
    final JdbcTemplate db;
    final TransactionTemplate tx;
    final ObjectMapper json;
    final Clock clock;
    @org.springframework.beans.factory.annotation.Value("${custody.books.enabled:false}") boolean booksEnabled;
    boolean nodesRequired;
    boolean fourWay;
    boolean ripple;
    private boolean production;
    @org.springframework.beans.factory.annotation.Autowired
    void approvalSource(org.springframework.core.env.Environment env){
        String source=env.getProperty("custody.approval-source","ripple");
        ripple="ripple".equals(source);
        if(!ripple && (!source.equals("legacy-test") || env.matchesProfiles("prod","production","demo")
             || !org.springframework.util.ClassUtils.isPresent("org.junit.jupiter.api.Test",Ledger.class.getClassLoader())))
            throw new IllegalStateException("Ripple Policy required");
    }
    @org.springframework.beans.factory.annotation.Autowired
    void nodePolicy(org.springframework.core.env.Environment env){
        production=env.matchesProfiles("prod","production");
        fourWay=env.matchesProfiles("prod","production") || env.getProperty("custody.books.four-way",Boolean.class,false);
        nodesRequired=env.matchesProfiles("prod") || env.getProperty("custody.nodes.required",Boolean.class,false);
    }
    final ObjectProvider<VaultPort> ports;
    final AuditArchive archive;

    Ledger(JdbcTemplate db,TransactionTemplate tx,ObjectMapper json,Clock clock,ObjectProvider<VaultPort> ports,AuditArchive archive){
        this.archive=archive;
        this.db=db; this.tx=tx; this.json=json; this.clock=clock; this.ports=ports;
    }
    long now(){return clock.instant().getEpochSecond();}
    static void require(boolean ok,int code,String reason){
        if(!ok) throw CustodyError.exception(code,reason);
    }
    VaultPort port(){
        var p=ports.getIfAvailable();
        require(p!=null,503,"VAULT_OFFLINE");
        return p;
    }
    VaultPort port(String firm,String network,String mode){
        var cold=port();
        if("cold".equals(mode))return cold;
        require("hot".equals(mode),409,"INTEGRITY");
        var hot=cold.hot(firm,network);
        require(hot!=null && hot!=cold,503,"HOT_VAULT_OFFLINE");
        return hot;
    }
    VaultPort port(Op op){
        if("transfer".equals(op.kind()))source(op);
        return port(op.firm(),op.network(),op.walletMode());
    }
    Op source(Op op){
        var w=wallet(op.firm(),op.wallet(),op.network());
        require(w.walletMode().equals(op.walletMode()),409,"INTEGRITY");
        return w;
    }
    static String hash(String s){
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(s.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    JsonNode parse(String s){
        try{return json.readTree(s);}catch(Exception e){throw new IllegalStateException(e);}
    }
    void audit(Actor a,String code,String id,String reason){
        db.update("insert into audit_event(firm,actor,action_code,ref,reason,ts) values(?,?,?,?,?,?)",
            a.firm(),a.actor(),code,id,reason,now());
    }
    @EventListener public void denied(SecurityDenied d){
        audit(new Actor(d.firm(),d.actor(),"",""),"DENIED",null,d.reason());
    }
    boolean lock(String firm){
        var rows=db.queryForList("select frozen from tenant where firm=? for update",Boolean.class,firm);
        require(!rows.isEmpty(),403,"TENANT");
        return rows.getFirst();
    }
    void verify(Op op){
        var d=parse(op.payload());
        require(hash(op.payload()).equals(op.digest()) && op.id().equals(d.path("id").textValue())
            && op.firm().equals(d.path("firm").textValue()) && op.network().equals(d.path("network").textValue())
            && op.maker().equals(d.path("maker").textValue()) && op.person().equals(d.path("person").textValue())
            && op.created()==d.path("created").longValue() && ("asset".equals(op.kind())?"asset-intent-1":"proxy-5").equals(d.path("policy").textValue())
            && Set.of("cold","hot").contains(op.walletMode())
            && (d.has("mode") ? op.walletMode().equals(d.path("mode").textValue())
                : "transfer".equals(op.kind()) && "cold".equals(op.walletMode()))
            && (op.kind().equals("asset") ? op.wallet().equals(d.path("asset").textValue())
                && Set.of("ADD","REMOVE").contains(d.path("action").asText()) && d.path("revision").asLong()>0
                && op.amount().signum()==0 && op.fee().signum()==0
                : op.kind().equals("wallet") ? op.wallet().equals(op.id())
                && op.amount().signum()==0 && op.fee().signum()==0 && !d.has("amount")
                : op.kind().equals("transfer") && op.wallet().equals(d.path("wallet").textValue())
                && op.amount().toString().equals(d.path("amount").textValue())
                && op.fee().toString().equals(d.path("fee").textValue())),409,"INTEGRITY");
    }
    Op get(String firm,String id,String kind){
        var rows=db.query("select * from operation where firm=? and id=? and kind=?",
            new DataClassRowMapper<>(Op.class),firm,id,kind);
        require(!rows.isEmpty(),404,"NOT_FOUND");
        verify(rows.getFirst());
        return rows.getFirst();
    }
    JsonNode view(Op op){
        return json.createObjectNode().put("id",op.id()).put("state",op.state())
            .put("digest",op.digest()).put("payload",op.payload());
    }
    JsonNode replay(String firm,String key,String fp){
        var r=db.query("select fingerprint,response from replay where firm=? and request_key=?",
            (rs,i)->List.of(rs.getString(1),rs.getString(2)),firm,key);
        if(r.isEmpty()) return null;
        require(fp.equals(r.getFirst().get(0)),409,"KEY_CONFLICT");
        return parse(r.getFirst().get(1));
    }
    String receiptOwner(Actor a){
        return hash(json.valueToTree(List.of("receipt-owner-v1",a.firm(),a.actor(),a.role(),a.person())).toString());
    }
    void verifyCaller(Actor a){
        // Only non-production fixtures invoke package-private methods without an HTTP identity.
        if(production || org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()!=null
            || !org.springframework.util.ClassUtils.isPresent("org.junit.jupiter.api.Test",Ledger.class.getClassLoader()))
            Access.revalidate(a);
    }
    JsonNode write(Actor a,String key,String route,JsonNode body,Supplier<Supplier<JsonNode>> prepare){
        ControlService.client(db,a);
        require(!ripple || !(route.startsWith("decision/") || route.startsWith("asset-decision/")),409,"RIPPLE_DECISION_ONLY");
        String fp=hash(json.valueToTree(List.of(a,key,route,body)).toString());
        try {
            var previous=replay(a.firm(),key,fp);
            if(previous!=null) return previous;
            Supplier<JsonNode> change=prepare.get();
            return tx.execute(status->{
                boolean frozen=lock(a.firm());
                verifyCaller(a);
                ControlService.client(db,a);
                var cached=replay(a.firm(),key,fp);
                if(cached!=null) return cached;
                require(!frozen || route.equals("freeze") || route.equals("unfreeze")
                    || route.startsWith("unfreeze/") || route.startsWith("alert/")
                    || route.equals("change") || route.startsWith("control/") || route.startsWith("case/") || route.equals("stop") || route.startsWith("reconcile/"),409,"FROZEN");
                var result=change.get();
                db.update("insert into replay values(?,?,?,?)",a.firm(),key,fp,result.toString());
                db.update("insert into ops_receipt(firm,request_key,route,ref,outcome,owner_hash) values(?,?,?,?,?,?)",a.firm(),key,route,
                    result.path("id").asText(route.contains("/")?route.substring(route.lastIndexOf('/')+1):""),
                    result.path("state").asText("RECORDED"),receiptOwner(a));
                // Recheck following any further row waits or external lookups. Failure rolls back all writes.
                verifyCaller(a);
                return result;
            });
        } catch(ResponseStatusException e){
            String reason=CustodyError.of(e.getReason()).name();
            audit(a,reason!=null && reason.startsWith("ANOMALY_")?"ANOMALY":"BLOCKED",null,reason);
            throw e;
        }
    }
    Policy policy(String f,String n){
        var r=db.query("select * from policy where firm=? and network=?",new DataClassRowMapper<>(Policy.class),f,n);
        require(!r.isEmpty() && NETWORKS.containsKey(n),403,"NETWORK_DISABLED");
        return r.getFirst();
    }
    Policy policy(String f,String n,String mode){
        var base=policy(f,n);
        if("cold".equals(mode))return base;
        require("hot".equals(mode),400,"INVALID_MODE");
        var rows=db.query("select * from hot_policy where firm=? and network=?",
            new DataClassRowMapper<>(Policy.class),f,n);
        require(!rows.isEmpty(),403,"HOT_DISABLED");
        return rows.getFirst();
    }
    Op wallet(String f,String id,String n){
        var w=get(f,id,"wallet");
        require("ACTIVE".equals(w.state()) && w.network().equals(n),409,"WALLET_UNAVAILABLE");
        return w;
    }
    private void afterObservation(Runnable remember){
        if(TransactionSynchronizationManager.isSynchronizationActive()){
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCompletion(int status){
                    var independent=new TransactionTemplate(tx.getTransactionManager());
                    independent.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
                    independent.executeWithoutResult(t->remember.run());
                }
            });
        }else remember.run();
    }
    BigInteger available(Op w,Balance b){
        require(b!=null && w.firm().equals(b.firm()) && w.id().equals(b.wallet()) && w.network().equals(b.network())
            && b.units()!=null && b.units().signum()>=0 && b.units().toString().length()<=36
            && b.observedAt()<=now() && b.observedAt()>=now()-30 && b.version()>=0 && b.version()<Long.MAX_VALUE
            && (w.requiredVersion()==null || b.version()>=w.requiredVersion())
            && (w.balanceVersion()==null || b.version()>=w.balanceVersion()),503,"BALANCE_UNVERIFIED");
        if(w.balanceVersion()!=null && b.version()==w.balanceVersion() && !b.units().equals(w.units())){
            afterObservation(()->db.update("""
                update operation set balance_observed=null,required_version=greatest(coalesce(required_version,0),?) where firm=? and id=? and kind='wallet'
                and balance_version=? and units=?
                """,b.version()+1,w.firm(),w.id(),b.version(),w.units()));
            throw CustodyError.exception(503,"BALANCE_UNVERIFIED");
        }
        DailyBooks.verifyBalance(this,w.id(),b.version(),b.units());

        var held=db.queryForObject("""
            select coalesce(sum(amount+fee),0) from operation where wallet=? and kind='transfer'
            and state not in ('SETTLED','REJECTED','EXPIRED')
            """,BigInteger.class,w.id());
        if(b.units().compareTo(held)<0){
            // The failed financial transaction rolls back. Persist only the observation
            // outside it so the dashboard cannot keep displaying the old surplus.
            Runnable remember=()->db.update("""
                update operation set balance_version=?,units=?,balance_observed=null
                where firm=? and id=? and kind='wallet' and (balance_version is null or balance_version<=?)
                """,b.version(),b.units(),w.firm(),w.id(),b.version());
            afterObservation(remember);
            throw CustodyError.exception(409,"RESERVATIONS_EXCEED_BALANCE");
        }
        db.update("""
            update operation set balance_observed=case when balance_version=? and balance_observed>?
              then balance_observed else ? end,balance_version=?,units=? where firm=? and id=?
            """,b.version(),b.observedAt(),b.observedAt(),b.version(),b.units(),w.firm(),w.id());
        return b.units().subtract(held);
    }
    void risk(String f,String n,Policy p,BigInteger total,String exclude,String mode){
        boolean hot="hot".equals(mode);
        limits(f,n,hot?policy(f,n):p,total,exclude,false);
        if(hot)limits(f,n,p,total,exclude,true);
    }
    private void limits(String f,String n,Policy p,BigInteger total,String exclude,boolean hot){
        String base=" from operation where firm=? and network=? and kind='transfer' and id<>? ";
        if(hot)base+="and wallet_mode='hot' ";
        var spent=db.queryForObject("select coalesce(sum(amount+fee),0)"+base+
            "and state not in ('EXPIRED','REJECTED') and (state<>'SETTLED' or dispatched>=?)",
            BigInteger.class,f,n,exclude,now()-86400);
        require(total.compareTo(p.singleLimit())<=0 && spent.add(total).compareTo(p.dayLimit())<=0,409,"LIMIT");
        String column=exclude.isEmpty()?"created":"dispatched";
        require(db.queryForObject("select count(*)"+base+"and "+column+">?",Long.class,
            f,n,exclude,now()-60)<p.perMinute(),429,"VELOCITY");
    }
    void quote(Quote q,String f,String n,String wallet,String alias,BigInteger amount,Policy p){
        require(q!=null && f.equals(q.firm()) && n.equals(q.network()) && wallet.equals(q.wallet())
            && alias.equals(p.alias()) && alias.equals(q.alias()) && amount.equals(q.amount())
            && q.revision()>0 && q.address()!=null && q.address().matches("[!-~]{1,512}")
            && q.fee()!=null && q.fee().toString().matches("[1-9][0-9]{0,34}") && q.expiresAt()>now(),
            409,"QUOTE_UNVERIFIED");
    }
    Supplier<JsonNode> prepare(Actor a,JsonNode body,boolean transfer){
        return prepare(a,body,transfer,null);
    }
    Supplier<JsonNode> prepare(Actor a,JsonNode body,boolean transfer,RebalanceService.Route route){
        String f=a.firm(), n=body.path("network").asText(), id=UUID.randomUUID().toString().replace("-","");
        String wallet=transfer?body.path("wallet").asText():id;
        String mode=transfer?wallet(f,wallet,n).walletMode():body.path("mode").asText("cold");
        Policy p=policy(f,n,mode);
        Policy platform="hot".equals(mode)?policy(f,n):p;
        VaultPort provider=transfer || "hot".equals(mode)?port(f,n,mode):null;
        String alias=body.path("destination").asText();
        if(transfer){
            require(p.alias().equals(alias) && body.path("amount_atomic").asText().matches("[1-9][0-9]{0,34}"),
                400,"INVALID_TRANSFER");
        }
        BigInteger amount=transfer?new BigInteger(body.path("amount_atomic").asText()):BigInteger.ZERO;
        Quote q=transfer?provider.quote(f,wallet,n,alias,amount):null;
        Balance b=transfer?provider.balance(f,wallet,n):null;
        return ()->{
            require(p.equals(policy(f,n,mode)) && (!"hot".equals(mode) || platform.equals(policy(f,n))),409,"POLICY_CHANGED");
            ControlService.guard(this,f,n,mode,wallet,NETWORKS.get(n),transfer);
            AssetIntentService.guardNative(this,f,n,mode);
            ObjectNode data=json.createObjectNode().put("id",id).put("firm",f).put("network",n)
                .put("policy","proxy-5").put("policyRevision",p.revision()).put("maker",a.actor())
                .put("person",a.person()).put("created",now());
            if(ripple)data.put("approvalSource","RIPPLE_POLICY");
            if(!transfer || "hot".equals(mode))data.put("mode",mode);
            if("hot".equals(mode))data.put("platformRevision",platform.revision());
            if(transfer){
                quote(q,f,n,wallet,alias,amount,p);
                var total=amount.add(q.fee());
                risk(f,n,p,total,"",mode);
                DailyBooks.guard(this,wallet);
                data.put("riskProfile",BehaviorRisk.check(this,f,n,wallet,a.actor(),total,"",q.address(),q.revision(),null,mode));
                var source=wallet(f,wallet,n);
                require(mode.equals(source.walletMode()),409,"INTEGRITY");
                if(route!=null){
                    RebalanceService.validate(this,source,route,q.address());
                    data.put("targetWallet",route.target()).put("routeRevision",route.revision());
                } else RebalanceService.requireExternal(this,source,q.address());
                var free=available(source,b);
                require(free.compareTo(total)>=0,409,"INSUFFICIENT");
                ControlService.funds(this,source,total,free.subtract(total),q.address(),"");
                data.put("wallet",wallet).put("destination",alias).put("amount",amount.toString())
                    .put("address",q.address()).put("fee",q.fee().toString()).put("revision",q.revision());
            }
            String kind=transfer?"transfer":"wallet";
            db.update("""
                insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,wallet_mode)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,id,f,kind,n,wallet,a.actor(),a.person(),transfer&&!ripple?"PENDING":"READY",amount,
                transfer?q.fee():BigInteger.ZERO,hash(data.toString()),data.toString(),data.get("created").longValue(),mode);
            if(route!=null)db.update("insert into rebalance_order values(?,?,?)",f,id,route.target());
            audit(a,"CREATED",id,hash(data.toString()));
            return view(get(f,id,kind));
        };
    }
    JsonNode decide(Actor a,String id,String digest,String decision){
        return decide(a,id,digest,decision,"transfer");
    }
    JsonNode decide(Actor a,String id,String digest,String decision,String kind){
        require(!ripple,409,"RIPPLE_DECISION_ONLY");
        Op op=get(a.firm(),id,kind);
        require(op.state().equals("PENDING") && op.created()>now()-900 && op.digest().equals(digest),409,"STALE");
        require(!a.actor().equals(op.maker()) && !a.person().equals(op.person()),403,"SELF_APPROVAL");
        if(decision.equals("reject")) db.update("update operation set state='REJECTED' where id=?",id);
        else {
            require(decision.equals("approve"),400,"DECISION");
            require(db.queryForObject("select count(*) from approval where op_id=? and (actor=? or person=?)",
                Integer.class,id,a.actor(),a.person())==0,409,"DUPLICATE_APPROVAL");
            db.update("insert into approval values(?,?,?,?)",id,a.actor(),a.person(),digest);
            db.update("update operation set state='READY' where id=? and (select count(*) from approval where op_id=?)=2",id,id);
        }
        audit(a,decision,id,digest);
        return view(get(a.firm(),id,kind));
    }
}
