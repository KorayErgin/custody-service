package studio.custody;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import java.util.function.Supplier;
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
class Ledger {
    static final Map<String,String> NETWORKS=Map.of("bitcoin","BTC","dogecoin","DOGE",
        "ethereum","ETH","avalanche-c","AVAX","solana","SOL","litecoin","LTC","cardano","ADA");
    record Op(String id,String firm,String kind,String network,String wallet,String maker,String person,
              String state,BigInteger amount,BigInteger fee,String digest,String payload,long created,
              Long baseline,Long requiredVersion,Long balanceVersion,BigInteger units) {
        Command command(){return new Command(firm,id,network,digest,payload);}
        Actor creator(){return new Actor(firm,maker,"maker",person);}
    }
    record Policy(String alias,BigInteger singleLimit,BigInteger dayLimit,int perMinute,long revision){}
    final JdbcTemplate db;
    final TransactionTemplate tx;
    final ObjectMapper json;
    final Clock clock;
    @org.springframework.beans.factory.annotation.Value("${custody.books.enabled:false}") boolean booksEnabled;
    final ObjectProvider<VaultPort> ports;
    final AuditArchive archive;

    Ledger(JdbcTemplate db,TransactionTemplate tx,ObjectMapper json,Clock clock,ObjectProvider<VaultPort> ports,AuditArchive archive){
        this.archive=archive;
        this.db=db; this.tx=tx; this.json=json; this.clock=clock; this.ports=ports;
    }
    long now(){return clock.instant().getEpochSecond();}
    static void require(boolean ok,int code,String reason){
        if(!ok) throw new ResponseStatusException(HttpStatus.valueOf(code),reason);
    }
    VaultPort port(){
        var p=ports.getIfAvailable();
        require(p!=null,503,"VAULT_OFFLINE");
        return p;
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
            && op.created()==d.path("created").longValue() && "proxy-5".equals(d.path("policy").textValue())
            && (op.kind().equals("wallet") ? op.wallet().equals(op.id()) && "cold".equals(d.path("mode").textValue())
                && op.amount().signum()==0 && op.fee().signum()==0 && !d.has("amount")
                : op.kind().equals("transfer") && !d.has("mode") && op.wallet().equals(d.path("wallet").textValue())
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
    JsonNode write(Actor a,String key,String route,JsonNode body,Supplier<Supplier<JsonNode>> prepare){
        String fp=hash(json.valueToTree(List.of(a,key,route,body)).toString());
        try {
            var previous=replay(a.firm(),key,fp);
            if(previous!=null) return previous;
            Supplier<JsonNode> change=prepare.get();
            return tx.execute(status->{
                boolean frozen=lock(a.firm());
                var cached=replay(a.firm(),key,fp);
                if(cached!=null) return cached;
                require(!frozen || route.equals("freeze") || route.equals("unfreeze")
                    || route.startsWith("unfreeze/") || route.startsWith("alert/")
                    || route.startsWith("reconcile/"),409,"FROZEN");
                var result=change.get();
                db.update("insert into replay values(?,?,?,?)",a.firm(),key,fp,result.toString());
                return result;
            });
        } catch(ResponseStatusException e){
            String reason=e.getReason();
            audit(a,reason!=null && reason.startsWith("ANOMALY_")?"ANOMALY":"BLOCKED",null,reason);
            throw e;
        }
    }
    Policy policy(String f,String n){
        var r=db.query("select * from policy where firm=? and network=?",new DataClassRowMapper<>(Policy.class),f,n);
        require(!r.isEmpty() && NETWORKS.containsKey(n),403,"NETWORK_DISABLED");
        return r.getFirst();
    }
    Op wallet(String f,String id,String n){
        var w=get(f,id,"wallet");
        require("ACTIVE".equals(w.state()) && w.network().equals(n),409,"WALLET_UNAVAILABLE");
        return w;
    }
    BigInteger available(Op w,Balance b){
        require(b!=null && w.firm().equals(b.firm()) && w.id().equals(b.wallet()) && w.network().equals(b.network())
            && b.units()!=null && b.units().signum()>=0 && b.units().toString().length()<=36
            && b.observedAt()<=now() && b.observedAt()>=now()-30 && b.version()>=0
            && (w.requiredVersion()==null || b.version()>=w.requiredVersion())
            && (w.balanceVersion()==null || b.version()>w.balanceVersion()
                || (b.version()==w.balanceVersion() && b.units().equals(w.units()))),503,"BALANCE_UNVERIFIED");
        DailyBooks.verifyBalance(this,w.id(),b.version(),b.units());
        db.update("update operation set balance_version=?,units=? where id=?",b.version(),b.units(),w.id());
        var held=db.queryForObject("""
            select coalesce(sum(amount+fee),0) from operation where wallet=? and kind='transfer'
            and state not in ('SETTLED','REJECTED','EXPIRED')
            """,BigInteger.class,w.id());
        require(b.units().compareTo(held)>=0,409,"RESERVATIONS_EXCEED_BALANCE");
        return b.units().subtract(held);
    }
    void risk(String f,String n,Policy p,BigInteger total,String exclude){
        String base=" from operation where firm=? and network=? and kind='transfer' and id<>? ";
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
        String f=a.firm(), n=body.path("network").asText(), id=UUID.randomUUID().toString().replace("-","");
        Policy p=policy(f,n);
        String wallet=transfer?body.path("wallet").asText():id;
        String alias=body.path("destination").asText();
        if(transfer){
            wallet(f,wallet,n);
            require(p.alias().equals(alias) && body.path("amount_atomic").asText().matches("[1-9][0-9]{0,34}"),
                400,"INVALID_TRANSFER");
        }
        BigInteger amount=transfer?new BigInteger(body.path("amount_atomic").asText()):BigInteger.ZERO;
        Quote q=transfer?port().quote(f,wallet,n,alias,amount):null;
        Balance b=transfer?port().balance(f,wallet,n):null;
        return ()->{
            require(p.equals(policy(f,n)),409,"POLICY_CHANGED");
            ObjectNode data=json.createObjectNode().put("id",id).put("firm",f).put("network",n)
                .put("policy","proxy-5").put("policyRevision",p.revision()).put("maker",a.actor())
                .put("person",a.person()).put("created",now());
            if(transfer){
                quote(q,f,n,wallet,alias,amount,p);
                var total=amount.add(q.fee());
                risk(f,n,p,total,"");
                DailyBooks.guard(this,wallet);
                data.put("riskProfile",BehaviorRisk.check(this,f,n,wallet,a.actor(),total,"",q.address(),q.revision(),null));
                require(available(wallet(f,wallet,n),b).compareTo(total)>=0,409,"INSUFFICIENT");
                data.put("wallet",wallet).put("destination",alias).put("amount",amount.toString())
                    .put("address",q.address()).put("fee",q.fee().toString()).put("revision",q.revision());
            } else data.put("mode","cold");
            String kind=transfer?"transfer":"wallet";
            db.update("""
                insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,id,f,kind,n,wallet,a.actor(),a.person(),transfer?"PENDING":"READY",amount,
                transfer?q.fee():BigInteger.ZERO,hash(data.toString()),data.toString(),data.get("created").longValue());
            audit(a,"CREATED",id,hash(data.toString()));
            return view(get(f,id,kind));
        };
    }
    JsonNode decide(Actor a,String id,String digest,String decision){
        Op op=get(a.firm(),id,"transfer");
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
        return view(get(a.firm(),id,"transfer"));
    }
}
