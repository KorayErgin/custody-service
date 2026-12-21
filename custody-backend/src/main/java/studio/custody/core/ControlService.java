package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.math.BigInteger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import studio.custody.security.*;
import studio.custody.vault.PolicyReader;
import static studio.custody.core.Ledger.*;

@Service
public class ControlService {
    final Ledger l;
    final Access access;
    final ObjectProvider<DispatchAuthority> auth;
    final ObjectProvider<PolicyReader> reader;
    ControlService(Ledger l, Access access,ObjectProvider<DispatchAuthority> auth,ObjectProvider<PolicyReader> reader){
        this.l=l;this.access=access;this.auth=auth;this.reader=reader;
    }
    static List<Map<String,Object>> rows(JdbcTemplate db,String sql,String f){
        return db.query(sql,(r,i)->{
            var m=new LinkedHashMap<String,Object>();
            for(int j=1;j<=r.getMetaData().getColumnCount();j++)
                m.put(r.getMetaData().getColumnLabel(j).toLowerCase(Locale.ROOT),r.getObject(j));
            return m;
        },f);
    }
    @SuppressWarnings("unchecked")
    public static void enrich(JdbcTemplate db,String f,Map<String,Object> out){
        out.put("stops",rows(db,"select id,scope,target,reason,maker,created from active_stop where firm=? order by created desc limit 500",f));
        out.put("cases",rows(db,"""
            select alert_id as id,state,note,assigned_to as owner,updated,seq from ops_case_event
            where firm=? order by seq desc limit 500
            """,f));
        var controls=rows(db,"select kind,target,setting,revision from active_control where firm=? and kind<>'RELEASE' order by kind,target limit 500",f);
        for(var c:controls)c.put("value",c.remove("setting"));
        out.put("controls",controls);
        var changes=rows(db,"""
            select id,kind,target,setting,reason,state,created,maker,digest,base,
              (select count(*) from ops_vote v where v.change_id=c.id) as approvals
            from ops_change c where firm=? order by created desc,id limit 500
            """,f);
        var pending=new ArrayList<>((List<Map<String,Object>>)out.getOrDefault("approvals",List.of()));
        for(var c:changes){
            c.put("value",c.remove("setting"));
            if(!"PENDING".equals(c.get("state")))continue;
            if(((Number)c.get("created")).longValue()+900<=((Number)out.get("observed_at")).longValue()){
                c.put("state","EXPIRED");
                continue;
            }
            var a=new LinkedHashMap<>(c);
            a.put("summary",c.get("kind")+" · "+c.get("target")+" → "+c.get("value")+" · "+c.get("reason"));
            a.put("kind","change");a.put("expires_at",((Number)c.get("created")).longValue()+900);
            pending.add(a);
        }
        out.put("changes",changes);
        out.put("approvals",pending);
        out.put("policyReceipts",rows(db,"""
            select o.id,p.request_id,o.state,p.received_at as observed_at from operation o
            join policy_receipt p on p.operation_id=o.id where o.firm=? order by p.received_at desc limit 200
            """,f));
    }
    private static void risk(Actor a){require("risk".equals(a.role()),403,"ROLE");}
    private static String id(){return UUID.randomUUID().toString().replace("-","");}
    private static String text(JsonNode b,String k){
        String v=b.path(k).textValue();
        boolean note=k.equals("note")||k.equals("reason");
        require(v!=null && v.equals(v.strip()) && v.length()>=(note?5:1) && v.length()<=(note?240:128)
            && v.codePoints().noneMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT),400,"FIELDS");
        return v;
    }
    public Object policy(Actor a,String id){
        risk(a);
        var kinds=l.db.queryForList("select kind from operation where id=? and firm=?",String.class,id,a.firm());
        require(kinds.size()==1,404,"NOT_FOUND");
        var op=l.get(a.firm(),id,kinds.getFirst());
        var client=reader.getIfAvailable();
        require(client!=null,503,"POLICY_UNAVAILABLE");
        PolicyReader.Snapshot s;
        try { s=client.current(op.command()); }
        catch(RuntimeException ex){throw CustodyError.exception(503,"POLICY_UNAVAILABLE");}
        long now=l.now();
        require(s!=null && op.command().equals(s.command()) && s.observedAt()<=now && s.observedAt()>=now-15
            && s.steps()!=null && s.policy()!=null && s.remaining()!=null
            && Set.of("OPEN","PENDING","PROCESSING","APPROVED","EXECUTING","EXECUTED","REJECTED","FAILED","EXPIRED","NOT_SUBMITTED").contains(s.state()),
            409,"POLICY_UNVERIFIED");
        return Map.of("id",id,"policy",s.policy(),"state",s.state(),"observed_at",s.observedAt(),
            "steps",s.steps(),"remaining",s.remaining());
    }
    public Object receipt(Actor a,String key){
        require(Set.of("risk","maker","checker").contains(a.role()),403,"ROLE");
        return l.db.query("select route,ref,outcome from ops_receipt where firm=? and request_key=? and (?='risk' or owner_hash=?)",
            (r,i)->Map.<String,Object>of("found",true,"route",r.getString(1),"ref",r.getString(2),"state",r.getString(3)),
            a.firm(),key,a.role(),l.receiptOwner(a)).stream().findFirst().orElse(Map.of("found",false));
    }
    public Object caseEvent(Actor a,String key,String alert,JsonNode b){
        risk(a);
        String state=text(b,"state"),note=text(b,"note");
        require(b.size()==2 && Set.of("OPEN","INVESTIGATING","ESCALATED","CLOSED","FALSE_POSITIVE").contains(state),400,"FIELDS");
        return l.write(a,key,"case/"+alert,b,()->()->{
            require(l.db.queryForObject("select count(*) from ops_alert where id=? and firm=?",Integer.class,alert,a.firm())==1,404,"NOT_FOUND");
            l.db.update("insert into ops_case_event(firm,alert_id,state,note,assigned_to,updated) values(?,?,?,?,?,?)",
                a.firm(),alert,state,note,a.actor(),l.now());
            l.audit(a,"CASE_"+state,alert,hash(note));
            return l.json.createObjectNode().put("id",alert).put("state",state);
        });
    }
    public Object stop(Actor a,String key,JsonNode b){
        risk(a);
        String scope=text(b,"scope"),target=text(b,"target"),reason=text(b,"reason");
        require(b.size()==3,400,"FIELDS");
        return l.write(a,key,"stop",b,()->()->{
            boolean ok=switch(scope){
                case "NETWORK" -> NETWORKS.containsKey(target);
                case "ASSET" -> NETWORKS.containsValue(target) || l.db.queryForObject(
                    "select count(*) from asset_control where firm=? and asset=?",Integer.class,a.firm(),target)>0;
                case "MODE" -> Set.of("hot","cold").contains(target);
                case "WALLET" -> l.get(a.firm(),target,"wallet")!=null;
                case "WITHDRAWAL" -> target.equals("all");
                default -> false;
            };
            require(ok,400,"FIELDS");
            String id=id();
            l.db.update("insert into ops_stop values(?,?,?,?,?,?,?)",id,a.firm(),scope,target,reason,a.actor(),l.now());
            l.audit(a,"STOP",id,hash(b.toString()));
            return l.json.createObjectNode().put("id",id).put("state","STOPPED");
        });
    }
    record Setting(String kind,String target,String value){}
    private Setting setting(String firm,String kind,String target,String v){
        boolean numeric=v.matches("[1-9][0-9]{0,34}");
        switch(kind){
            case "SINGLE_LIMIT","DAILY_LIMIT","MIN_RESERVE" -> {
                var parts=target.split("[.]",-1);
                require(parts.length==2 && numeric,400,"FIELDS");
                var p=l.policy(firm,parts[0],parts[1]);
                if(!kind.equals("MIN_RESERVE"))require(new BigInteger(v).compareTo(
                    kind.equals("SINGLE_LIMIT")?p.singleLimit():p.dayLimit())<=0,409,"LIMIT");
            }
            case "HOT_TARGET" -> {require(NETWORKS.containsKey(target)&&v.matches("[1-9][0-9]?"),400,"FIELDS");}
            case "RELEASE" -> require(v.equals("RESUME") && l.db.queryForObject(
                "select count(*) from active_stop where firm=? and id=?",Integer.class,firm,target)==1,409,"STALE");
            case "DENY_ADDRESS","ALLOW_ADDRESS" -> {
                require(NETWORKS.containsKey(target)&&v.matches("[!-~]{1,128}"),400,"FIELDS");
                return new Setting("ADDRESS",target+"."+hash(v.toLowerCase(Locale.ROOT)),kind);
            }
            case "BLOCK_CLIENT","RESTORE_CLIENT" -> {
                require(target.matches("[A-Za-z0-9][A-Za-z0-9_:.@-]{0,127}") &&
                    v.equals(kind.equals("BLOCK_CLIENT")?"BLOCK":"RESTORE"),400,"FIELDS");
                require(l.db.queryForObject("select count(*) from platform_identity where firm=? and actor=? and role_name='maker'",
                    Integer.class,firm,target)==1,409,"CLIENT_NOT_ELIGIBLE");
                return new Setting("CLIENT",target,v);
            }
            default -> throw CustodyError.exception(400,"FIELDS");
        }
        return new Setting(kind,target,v);
    }
    private long revision(String firm,Setting s){
        return l.db.queryForObject("select coalesce(max(revision),0) from ops_control where firm=? and kind=? and target=?",
            Long.class,firm,s.kind(),s.target());
    }
    record Change(String id,Actor requester,String kind,String target,String value,String reason,long created,long base){}
    String digest(Change c){return hash(l.json.valueToTree(List.of("control-v1",c)).toString());}
    public Object change(Actor a,String key,JsonNode b){
        risk(a);
        String kind=text(b,"kind"),target=text(b,"target"),v=text(b,"value"),reason=text(b,"reason");
        require(b.size()==4,400,"FIELDS");
        return l.write(a,key,"change",b,()->()->{
            if(l.lock(a.firm()))require(Set.of("DENY_ADDRESS","BLOCK_CLIENT").contains(kind),409,"FROZEN");
            var s=setting(a.firm(),kind,target,v);
            var c=new Change(id(),a,kind,target,v,reason,l.now(),revision(a.firm(),s));
            l.db.update("update ops_change set state='EXPIRED' where firm=? and state='PENDING' and created<=?",a.firm(),l.now()-900);
            l.db.update("insert into ops_change values(?,?,?,?,?,?,?,?,?,?,?,'PENDING')",c.id(),a.firm(),kind,target,v,reason,
                a.actor(),a.person(),c.created(),digest(c),c.base());
            l.audit(a,"CONTROL_REQUEST",c.id(),digest(c));
            return l.json.createObjectNode().put("id",c.id()).put("digest",digest(c)).put("state","PENDING");
        });
    }
    private void active(Actor a){
        client(l.db,a);
        var current=auth.getIfAvailable();
        require(current!=null,503,"AUTHORITY_UNAVAILABLE");
        require(current.active(a),403,"ROLE_REVOKED");
    }
    public Object decide(Actor a,String key,String id,JsonNode b){
        String choice=text(b,"decision"),d=text(b,"digest");
        require(b.size()==2 && a.role().equals("checker"),403,"ROLE");
        access.checkDecision(d,choice);
        return l.write(a,key,"control/"+id,b,()->()->{
            var requests=l.db.query("select * from ops_change where firm=? and id=? and state='PENDING' and digest=?",
                (r,i)->new Change(id,new Actor(a.firm(),r.getString("maker"),"risk",r.getString("person")),
                r.getString("kind"),r.getString("target"),r.getString("setting"),r.getString("reason"),
                r.getLong("created"),r.getLong("base")),a.firm(),id,d);
            require(requests.size()==1,409,"STALE");
            var c=requests.getFirst();
            require(c.created()>l.now()-900 && c.created()<=l.now() && d.equals(digest(c)),409,"STALE");
            var voters=l.db.query("select actor,person from ops_vote where change_id=?",
                (r,i)->new Actor(a.firm(),r.getString(1),"checker",r.getString(2)),id);
            require(!a.actor().equals(c.requester().actor()) && !a.person().equals(c.requester().person()),403,"SELF_APPROVAL");
            require(voters.size()<2 && voters.stream().noneMatch(v->a.actor().equals(v.actor()) || a.person().equals(v.person())),409,"DUPLICATE_APPROVAL");
            active(a);
            String state="REJECTED";
            if(choice.equals("approve")){
                if(l.lock(a.firm()))require(Set.of("DENY_ADDRESS","BLOCK_CLIENT").contains(c.kind()),409,"FROZEN");
                active(c.requester());
                voters.forEach(this::active);
                var s=setting(a.firm(),c.kind(),c.target(),c.value());
                require(c.base()==revision(a.firm(),s),409,"STALE");
                l.db.update("insert into ops_vote values(?,?,?)",id,a.actor(),a.person());
                state="PENDING";
                if(!voters.isEmpty()){
                    l.db.update("insert into ops_control values(?,?,?,?,?,?)",a.firm(),s.kind(),s.target(),c.base()+1,s.value(),id);
                    state="APPLIED";
                }
            }
            access.checkDecision(d,choice);
            l.db.update("update ops_change set state=? where id=?",state,id);
            l.audit(a,"CONTROL_"+state,id,d);
            return l.json.createObjectNode().put("id",id).put("state",state);
        });
    }
    static void client(JdbcTemplate db,Actor a){
        if(!"maker".equals(a.role()))return;
        require(db.queryForObject("select count(*) from active_control where firm=? and kind='CLIENT' and target=? and setting='BLOCK'",
            Integer.class,a.firm(),a.actor())==0,403,"CLIENT_BLOCKED");
    }
    static void guard(Ledger l,String f,String n,String mode,String wallet,String asset,boolean transfer){
        require(l.db.queryForObject("""
            select count(*) from active_stop where firm=? and
             ((scope='NETWORK' and target=?) or (scope='MODE' and target=?) or (scope='WALLET' and target=?)
               or (scope='ASSET' and target=?) or (scope='WITHDRAWAL' and target=?))
            """,Integer.class,f,n,mode,wallet,asset,transfer?"all":"")==0,409,"SCOPE_STOPPED");
    }
    static void funds(Ledger l,Op w,BigInteger total,BigInteger remaining,String address,String exclude){
        var values=new HashMap<String,String>();
        l.db.query("select kind,setting from active_control where firm=? and target in (?,?)",
            (org.springframework.jdbc.core.RowCallbackHandler)r->values.put(r.getString(1),r.getString(2)),w.firm(),
            w.network()+"."+w.walletMode(),w.network()+"."+hash(address.toLowerCase(Locale.ROOT)));
        require(!"DENY_ADDRESS".equals(values.get("ADDRESS")),409,"ADDRESS_BLOCKED");
        if(values.containsKey("MIN_RESERVE"))require(remaining.compareTo(new BigInteger(values.get("MIN_RESERVE")))>=0,409,"RESERVE_FLOOR");
        if(values.containsKey("SINGLE_LIMIT"))require(total.compareTo(new BigInteger(values.get("SINGLE_LIMIT")))<=0,409,"LIMIT");
        if(values.containsKey("DAILY_LIMIT")){
            var spent=l.db.queryForObject("""
                select coalesce(sum(amount+fee),0) from operation where firm=? and network=? and wallet_mode=?
                and kind='transfer' and id<>? and state not in ('EXPIRED','REJECTED') and (state<>'SETTLED' or dispatched>=?)
                """,BigInteger.class,w.firm(),w.network(),w.walletMode(),exclude,l.now()-86400);
            require(total.add(spent).compareTo(new BigInteger(values.get("DAILY_LIMIT")))<=0,409,"LIMIT");
        }
    }
}
