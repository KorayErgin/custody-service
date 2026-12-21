package studio.custody;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.security.Actor;

@RestController
@RequestMapping("/v1/alerts")
class AlertsApi {
    private final Ledger ledger;
    AlertsApi(Ledger ledger){this.ledger=ledger;}

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    org.springframework.http.ResponseEntity<?> error(org.springframework.web.server.ResponseStatusException e){
        return org.springframework.http.ResponseEntity.status(e.getStatusCode())
            .body(java.util.Map.of("error",e.getReason()));
    }

    private void authorize(Actor actor){
        if(!"risk".equals(actor.role())){
            ledger.audit(actor,"DENIED",null,"ROLE");
            Ledger.require(false,403,"ROLE");
        }
    }

    record OpenAlert(String id,String code,String ref,long created){}
    @GetMapping
    List<OpenAlert> open(@AuthenticationPrincipal Actor actor){
        authorize(actor);
        return ledger.db.query("""
            select id,code,ref,created from ops_alert
            where firm=? and acked_at is null order by
                case when code in ('RETENTION_DELAY','BOOK_BREAK','FROZEN','UNFROZEN','UNKNOWN_TIMEOUT','ANOMALY') then 0 else 1 end,
                created,id limit 100
            """,(rs,i)->new OpenAlert(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4)),
            actor.firm());
    }

    @PostMapping("/{id}/ack")
    JsonNode acknowledge(@AuthenticationPrincipal Actor actor,@PathVariable String id,
                         @RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        authorize(actor);
        Ledger.require(body.isObject() && body.isEmpty() && id.matches("[0-9a-f]{32}"),400,"FIELDS");
        return ledger.write(actor,key,"alert/"+id,body,()->()->{
            int changed=ledger.db.update("""
                update ops_alert set acked_at=? where id=? and firm=? and acked_at is null
                """,ledger.now(),id,actor.firm());
            Ledger.require(changed==1,404,"NO_OPEN_ALERT");
            ledger.audit(actor,"ALERT_ACK",id,null);
            return ledger.json.createObjectNode().put("id",id).put("acknowledged",true);
        });
    }
}
