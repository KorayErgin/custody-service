package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.security.*;
import static studio.custody.core.Ledger.*;

@RestController
@RequestMapping("/v1")
class ProxyApi {
    private final Ledger l;
    private final Access access;
    private final Dispatcher dispatcher;
    ProxyApi(Ledger l,Access access,Dispatcher dispatcher){
        this.l=l;this.access=access;this.dispatcher=dispatcher;
    }

    void check(Actor a,String role,JsonNode body,String... names){
        if(!role.equals(a.role())){
            l.audit(a,"DENIED",null,"ROLE");
            require(false,403,"ROLE");
        }
        require(body.isObject() && body.size()==names.length,400,"FIELDS");
        for(String key:names) require(body.path(key).isTextual(),400,"FIELDS");
    }
    @GetMapping("/wallets/{id}/reconciliation")
    Object books(@AuthenticationPrincipal Actor a,@PathVariable String id){
        check(a,"risk",l.json.createObjectNode());
        l.get(a.firm(),id,"wallet");
        return new DailyBooks(l).status(id);
    }
    @PostMapping("/wallets/{id}/reconciliation")
    Object reconcileBooks(@AuthenticationPrincipal Actor a,@PathVariable String id,
                          @RequestHeader("Idempotency-Key") String k,@RequestBody JsonNode body){
        check(a,"risk",body);
        return l.write(a,k,"reconcile/books/"+id,body,()->()->new DailyBooks(l).run(a,id));
    }
    @GetMapping("/networks")
    Object networks(@AuthenticationPrincipal Actor a){
        return l.db.queryForList("select network from policy where firm=? order by network",String.class,a.firm())
            .stream().filter(NETWORKS::containsKey).map(n->Map.of("network",n,"asset",NETWORKS.get(n))).toList();
    }
    @PostMapping("/wallets")
    Object create(@AuthenticationPrincipal Actor a,@RequestHeader("Idempotency-Key") String k,@RequestBody JsonNode body){
        if(body.has("mode"))check(a,"maker",body,"network","mode");
        else check(a,"maker",body,"network");
        return l.write(a,k,"wallet",body,()->l.prepare(a,body,false));
    }
    @GetMapping("/wallets/{id}")
    Object wallet(@AuthenticationPrincipal Actor a,@PathVariable String id){
        return l.view(l.get(a.firm(),id,"wallet"));
    }
    @GetMapping("/wallets/{id}/balance")
    Object balance(@AuthenticationPrincipal Actor a,@PathVariable String id){
        String n=l.get(a.firm(),id,"wallet").network();
        var wallet=l.wallet(a.firm(),id,n);
        var b=l.port(wallet).balance(a.firm(),id,n);
        return l.tx.execute(s->{
            l.lock(a.firm());
            l.verifyCaller(a);
            var usable=l.available(l.wallet(a.firm(),id,n),b);
            return Map.of("network",n,"available_atomic",usable.toString(),"units_atomic",b.units().toString(),
                "version",b.version(),"observed_at",b.observedAt());
        });
    }
    @PostMapping("/transfers")
    Object transfer(@AuthenticationPrincipal Actor a,@RequestHeader("Idempotency-Key") String k,@RequestBody JsonNode body){
        check(a,"maker",body,"wallet","network","destination","amount_atomic");
        return l.write(a,k,"transfer",body,()->l.prepare(a,body,true));
    }
    @GetMapping("/transfers/{id}")
    Object status(@AuthenticationPrincipal Actor a,@PathVariable String id){
        return l.view(l.get(a.firm(),id,"transfer"));
    }
    @PostMapping("/transfers/{id}/decisions")
    Object decide(@AuthenticationPrincipal Actor a,@PathVariable String id,
                  @RequestHeader("Idempotency-Key") String k,@RequestBody JsonNode body){
        check(a,"checker",body,"digest","decision");
        String d=body.get("digest").textValue(), choice=body.get("decision").textValue();
        access.checkDecision(d,choice);
        return l.write(a,k,"decision/"+id,body,()->()->{
            access.checkDecision(d,choice);
            return l.decide(a,id,d,choice);
        });
    }
    @PostMapping("/freeze")
    Object freeze(@AuthenticationPrincipal Actor a,@RequestHeader("Idempotency-Key") String k,@RequestBody JsonNode body){
        check(a,"risk",body);
        return l.write(a,k,"freeze",body,()->()->{
            l.db.update("update tenant set frozen=true where firm=?",a.firm());
            UnfreezeService.invalidate(l,a.firm());
            l.audit(a,"FROZEN",null,null);
            return l.json.createObjectNode().put("frozen",true);
        });
    }
    @GetMapping("/events")
    Object events(@AuthenticationPrincipal Actor a){
        require(a.role().equals("risk"),403,"ROLE");
        return l.db.queryForList("""
            select row_number() over(order by e.seq) as seq,firm,actor,action_code,ref,reason,ts
            from audit_event e where firm=? order by e.seq desc limit 100
            """,a.firm());
    }

    @GetMapping("/reconciliations")
    Object reconciliations(@AuthenticationPrincipal Actor a,
            @RequestParam(defaultValue="") String afterId){
        require("risk".equals(a.role()),403,"ROLE");
        require(afterId.isEmpty() || afterId.matches("[0-9a-f]{32}"),400,"INVALID_CURSOR");
        return l.db.queryForList("""
            select id,kind,network,digest,dispatched,retry_at from operation
            where firm=? and state='UNKNOWN' and id>? order by id limit 100
            """,a.firm(),afterId);
    }

    @PostMapping("/reconciliations/{id}")
    Object requestStatus(@AuthenticationPrincipal Actor a,@PathVariable String id,
                         @RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        check(a,"risk",body,"digest");
        return l.write(a,key,"reconcile/"+id,body,()->()->{
            var rows=l.db.queryForList("select kind from operation where firm=? and id=?",String.class,a.firm(),id);
            require(!rows.isEmpty(),404,"NOT_FOUND");
            var op=l.get(a.firm(),id,rows.getFirst());
            require(op.digest().equals(body.get("digest").textValue()) && op.state().equals("UNKNOWN"),409,"STALE");
            require(dispatcher.canReconcile(),503,"RECONCILIATION_OFFLINE");
            if("asset".equals(op.kind()))AssetIntentService.connector(l,op.firm(),op.network(),op.walletMode());
            else l.port(op);
            require(l.db.queryForObject("""
                select count(*) from audit_event where firm=? and ref=? and action_code='RECONCILE_REQUESTED'
                and ts>?
                """,Integer.class,a.firm(),id,l.now()-30)==0,429,"RECONCILIATION_COOLDOWN");
            l.db.update("update operation set retry_at=? where id=? and state='UNKNOWN'",l.now(),id);
            l.audit(a,"RECONCILE_REQUESTED",id,op.digest());
            return l.json.createObjectNode().put("id",id).put("state","UNKNOWN").put("queued",true);
        });
    }
}
