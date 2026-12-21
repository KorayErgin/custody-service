package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import studio.custody.security.*;
import studio.custody.vault.AssetIntentPort;
import static studio.custody.core.Ledger.*;

@org.springframework.stereotype.Service
public class AssetIntentService {
    private final Ledger l;
    private final Access access;
    AssetIntentService(Ledger l,Access access){this.l=l;this.access=access;}
    record Control(String domain,long revision,boolean enabled,Long clearance){}
    static Control control(Ledger l,String f,String n,String mode,String asset){
        return l.db.query("""
            select c.domain_id,c.revision,c.enabled,c.clearance_at from asset_control c
            join vault_domain d on c.domain_id=d.domain_id and c.firm=d.firm and c.wallet_mode=d.wallet_mode
            where c.firm=? and c.network=? and c.wallet_mode=? and c.asset=?
            """,(r,i)->new Control(r.getString(1),r.getLong(2),r.getBoolean(3),r.getObject(4,Long.class)),
            f,n,mode,asset).stream().findFirst().orElse(null);
    }
    static AssetIntentPort connector(Ledger l,String firm,String network,String mode){
        var adapter=l.port(firm,network,mode).assetIntents();
        require(adapter!=null,503,"ASSET_INTENT_OFFLINE");
        return adapter;
    }
    static void pending(Ledger l,String f,String n,String mode,String asset,String exclude){
        require(l.db.queryForObject("""
            select count(*) from pending_asset_change
            where firm=? and network=? and wallet_mode=? and asset=? and operation_id<>?
            """,Integer.class,f,n,mode,asset,exclude)==0,409,"ASSET_CHANGE_PENDING");
    }
    // Called under the same platform lock as wallet creation, reservation and dispatch.
    static void guardNative(Ledger l,String f,String n,String mode){
        NodeHealth.guard(l,f,n,false);
        var asset=NETWORKS.get(n);
        pending(l,f,n,mode,asset,"");
        require(l.db.queryForObject("""
            select count(*) from asset_control where firm=? and network=? and wallet_mode=? and asset=? and not enabled
            """,Integer.class,f,n,mode,asset)==0,409,"ASSET_STATE");
    }
    static Control validate(Ledger l,String f,String n,String mode,String asset,String action,String exclude){
        var c=control(l,f,n,mode,asset);
        require(c!=null,403,"ASSET_NOT_CONFIGURED");
        require(c.enabled()=="REMOVE".equals(action),409,"ASSET_STATE");
        NodeHealth.guard(l,f,n,true);
        pending(l,f,n,mode,asset,exclude);
        if(c.enabled()){
            long now=l.now();
            require(c.clearance()!=null && c.clearance()<=now && c.clearance()>=now-30,409,"ASSET_CLEARANCE_REQUIRED");
            if(asset.equals(NETWORKS.get(n))){
                require(l.db.queryForObject("""
                    select count(*) from rebalance_order b join operation t on b.operation_id=t.id and t.firm=b.firm
                      join operation w on b.target_wallet=w.id and w.firm=b.firm
                    where b.firm=? and w.network=? and w.wallet_mode=? and t.state not in ('EXPIRED','REJECTED')
                      and (t.state<>'SETTLED' or w.balance_observed is null or not exists(
                        select 1 from settlement_record s where s.operation_id=t.id and s.recorded_at<w.balance_observed))
                    """,Integer.class,f,n,mode)==0,409,"ASSET_IN_USE");
                if(l.booksEnabled){
                    var wallets=l.db.queryForList("""
                        select id from operation where firm=? and network=? and wallet_mode=?
                        and kind='wallet' and state='ACTIVE'
                        """,String.class,f,n,mode);
                    for(String wallet:wallets)DailyBooks.guard(l,wallet);
                }
                require(l.db.queryForObject("""
                    select count(*) from operation where firm=? and network=? and wallet_mode=? and
                    ((kind in ('transfer','wallet') and state in ('PENDING','READY','UNKNOWN')) or
                    (kind='wallet' and state='ACTIVE' and (units is null or units<>0 or balance_observed is null
                      or balance_observed<? or balance_observed>? or balance_version is null or balance_version<required_version)))
                    """,Integer.class,f,n,mode,now-30,now)==0,409,"ASSET_IN_USE");
            }
        }
        return c;
    }
    static void recheck(Ledger l,Op op,JsonNode data){
        String action=data.path("action").asText();
        var c=validate(l,op.firm(),op.network(),op.walletMode(),op.wallet(),action,op.id());
        require(c.revision()==data.path("revision").asLong() && c.domain().equals(data.path("domain").asText())
            && l.db.queryForObject("""
                select count(*) from asset_change where operation_id=? and firm=? and network=? and wallet_mode=?
                    and asset=? and action=? and revision=? and domain_id=?
                """,Integer.class,op.id(),op.firm(),op.network(),op.walletMode(),op.wallet(),action,c.revision(),c.domain())==1,409,"STALE");
    }
    public JsonNode create(Actor a,String key,JsonNode b){
        require("maker".equals(a.role()),403,"ROLE");
        require(b.isObject() && b.size()==4 && List.of("network","mode","asset","action").stream()
            .allMatch(k->b.path(k).isTextual()),400,"FIELDS");
        String f=a.firm(),n=b.get("network").asText(),mode=b.get("mode").asText(),
            asset=b.get("asset").asText(),action=b.get("action").asText();
        require(NETWORKS.containsKey(n) && Set.of("cold","hot").contains(mode)
            && asset.matches("[A-Z0-9][A-Z0-9._-]{0,31}") && Set.of("ADD","REMOVE").contains(action),400,"FIELDS");
        return l.write(a,key,"asset-intent",b,()->()->{
            ControlService.guard(l,f,n,mode,"",asset,false);
            var c=validate(l,f,n,mode,asset,action,"");
            connector(l,f,n,mode);
            String id=UUID.randomUUID().toString().replace("-","");
            long now=l.now();
            var payload=l.json.createObjectNode().put("policy","asset-intent-1").put("firm",f).put("id",id)
                .put("network",n).put("maker",a.actor()).put("person",a.person()).put("created",now)
                .put("mode",mode).put("asset",asset).put("action",action).put("domain",c.domain())
                .put("revision",c.revision());
            if(l.ripple)payload.put("approvalSource","RIPPLE_POLICY");
            String raw=payload.toString();
            l.db.update("""
                insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,wallet_mode)
                values(?,?,'asset',?,?,?,?,?,0,0,?,?,?,?)
                """,id,f,n,asset,a.actor(),a.person(),l.ripple?"READY":"PENDING",hash(raw),raw,now,mode);
            l.db.update("insert into asset_change(operation_id,firm,network,wallet_mode,asset,revision,action,domain_id) values(?,?,?,?,?,?,?,?)",
                id,f,n,mode,asset,c.revision(),action,c.domain());
            l.audit(a,"CREATED",id,hash(raw));
            return l.view(l.get(f,id,"asset"));
        });
    }
    public JsonNode status(Actor a,String id){
        var op=l.get(a.firm(),id,"asset");
        var result=(com.fasterxml.jackson.databind.node.ObjectNode)l.view(op);
        if("ACCEPTED".equals(op.state()))result.put("request_id",l.db.queryForObject(
            "select request_id from intent_receipt where operation_id=?",String.class,id));
        if("UNKNOWN".equals(op.state()))result.put("warning","INTENT_UNKNOWN");
        return result;
    }
    public JsonNode decide(Actor a,String id,
                    String key,JsonNode b){
        require("checker".equals(a.role()),403,"ROLE");
        require(b.isObject() && b.size()==2 && b.path("digest").isTextual() && b.path("decision").isTextual(),400,"FIELDS");
        String digest=b.get("digest").asText(),choice=b.get("decision").asText();
        access.checkDecision(digest,choice);
        return l.write(a,key,"asset-decision/"+id,b,()->()->{
            access.checkDecision(digest,choice);
            return l.decide(a,id,digest,choice,"asset");
        });
    }
}
