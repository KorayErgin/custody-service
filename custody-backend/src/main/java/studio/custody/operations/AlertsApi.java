package studio.custody.operations;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.security.Actor;
import studio.custody.core.AlertService;
import studio.custody.core.CustodyError;

@RestController
@RequestMapping("/v1/alerts")
class AlertsApi {
    private final AlertService service;
    AlertsApi(AlertService service){this.service=service;}

    @GetMapping
    List<AlertService.OpenAlert> open(@AuthenticationPrincipal Actor actor){
        return service.open(actor);
    }

    @PostMapping("/{id}/ack")
    JsonNode acknowledge(@AuthenticationPrincipal Actor actor,@PathVariable String id,
                         @RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        return service.acknowledge(actor,id,key,body);
    }
}
