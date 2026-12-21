package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import studio.custody.security.*;
import static studio.custody.core.Ledger.*;

@org.springframework.stereotype.Service
public class UnfreezeService {
    private final Ledger l;
    private final Access access;
    private final ObjectProvider<DispatchAuthority> authorities;
    private static final long TTL=900;
    UnfreezeService(Ledger l,Access access,ObjectProvider<DispatchAuthority> authorities){
        this.l=l; this.access=access; this.authorities=authorities;
    }
    private record Request(String id,Actor requester,long created,String digest,String state){}

    // Must share the freeze transaction and tenant lock.
    static void invalidate(Ledger ledger,String firm){
        ledger.db.update("update unfreeze_request set state='INVALIDATED' where firm=? and state='PENDING'",firm);
    }
    private String digest(String id,Actor a,long created){
        return hash(l.json.valueToTree(List.of("unfreeze-v1",id,a.firm(),a.actor(),a.person(),created)).toString());
    }
    private Request load(String firm,String id){
        var rows=l.db.query("select * from unfreeze_request where firm=? and id=?",
            (rs,i)->new Request(id,new Actor(firm,rs.getString("requester"),"risk",rs.getString("person")),
                rs.getLong("created"),rs.getString("digest"),rs.getString("state")),firm,id);
        require(!rows.isEmpty(),404,"NOT_FOUND");
        var r=rows.getFirst();
        require(digest(id,r.requester(),r.created()).equals(r.digest()),409,"INTEGRITY");
        return r;
    }
    private List<Actor> votes(Request r){
        return l.db.query("select actor,person from unfreeze_vote where request_id=? order by actor",
            (rs,i)->new Actor(r.requester().firm(),rs.getString(1),"checker",rs.getString(2)),r.id());
    }
    private JsonNode view(Request r){
        String state="PENDING".equals(r.state()) && r.created()<=l.now()-TTL?"EXPIRED":r.state();
        return l.json.createObjectNode().put("id",r.id()).put("state",state).put("digest",r.digest())
            .put("created",r.created()).put("expires_at",r.created()+TTL).put("requester",r.requester().actor())
            .put("approvals",votes(r).size());
    }
    public JsonNode status(Actor a,String id){
        require(Set.of("risk","checker").contains(a.role()),403,"ROLE");
        return l.tx.execute(t->{ l.lock(a.firm()); return view(load(a.firm(),id)); });
    }
    public JsonNode create(Actor a,String key,JsonNode body){
        require("risk".equals(a.role()),403,"ROLE");
        require(body.isObject() && body.isEmpty(),400,"FIELDS");
        return l.write(a,key,"unfreeze",body,()->()->{
            require(l.lock(a.firm()),409,"NOT_FROZEN");
            long now=l.now();
            l.db.update("update unfreeze_request set state='EXPIRED' where firm=? and state='PENDING' and created<=?",a.firm(),now-TTL);
            require(l.db.queryForObject("select count(*) from unfreeze_request where firm=? and state='PENDING'",
                Integer.class,a.firm())==0,409,"REQUEST_EXISTS");
            String id=UUID.randomUUID().toString().replace("-","");
            String d=digest(id,a,now);
            l.db.update("insert into unfreeze_request(id,firm,requester,person,created,digest,state) values(?,?,?,?,?,?,'PENDING')",
                id,a.firm(),a.actor(),a.person(),now,d);
            l.audit(a,"UNFREEZE_REQUESTED",id,d);
            return view(load(a.firm(),id));
        });
    }
    private void active(Actor a){
        ControlService.client(l.db,a);
        boolean valid;
        try{valid=authorities.getObject().active(a);}
        catch(RuntimeException unavailable){throw CustodyError.exception(503,"AUTHORITY_UNAVAILABLE");}
        require(valid,403,"ROLE_REVOKED");
    }
    private boolean distinct(Actor a,Actor b){
        return !a.actor().equals(b.actor()) && !a.person().equals(b.person());
    }
    public JsonNode decide(Actor a,String id,
            String key,JsonNode body){
        require(body.isObject() && body.size()==2 && body.path("decision").isTextual() && body.path("digest").isTextual(),400,"FIELDS");
        String choice=body.get("decision").textValue(),d=body.get("digest").textValue();
        access.checkDecision(d,choice);
        return l.write(a,key,"unfreeze/"+id,body,()->{
            var r=load(a.firm(),id);
            require(r.digest().equals(d) && "PENDING".equals(r.state()) && r.created()>l.now()-TTL,409,"STALE");
            require(distinct(a,r.requester()),403,"SELF_APPROVAL");
            var previous=votes(r);
            require(previous.size()<2 && previous.stream().allMatch(v->distinct(v,a) && distinct(v,r.requester())),409,"DUPLICATE_APPROVAL");
            // Early denial, then revalidate after waiting for the tenant lock.
            active(a);
            if(choice.equals("approve")){
                active(r.requester());
                previous.forEach(this::active);
            }
            return ()->{
                require(l.lock(a.firm()) && r.equals(load(a.firm(),id)) && previous.equals(votes(r))
                    && r.created()>l.now()-TTL && r.created()<=l.now(),409,"STALE");
                access.checkDecision(d,choice);
                active(a);
                if(choice.equals("approve")){
                    active(r.requester());
                    previous.forEach(this::active);
                }
                if(choice.equals("reject")){
                    l.db.update("update unfreeze_request set state='REJECTED' where id=?",id);
                    l.audit(a,"UNFREEZE_REJECTED",id,d);
                }else{
                    l.db.update("insert into unfreeze_vote(request_id,actor,person) values(?,?,?)",id,a.actor(),a.person());
                    l.audit(a,"UNFREEZE_APPROVED",id,d);
                    if(previous.size()==1){
                        l.db.update("update unfreeze_request set state='APPLIED' where id=?",id);
                        require(l.db.update("update tenant set frozen=false where firm=? and frozen=true",a.firm())==1,409,"NOT_FROZEN");
                        l.audit(a,"UNFROZEN",id,d);
                    }
                }
                return view(load(a.firm(),id));
            };
        });
    }
}
