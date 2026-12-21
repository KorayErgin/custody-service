package studio.custody.operations;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.core.RebalanceService;
import studio.custody.security.Actor;

@RestController
class RebalanceApi {
    private final RebalanceService service;
    RebalanceApi(RebalanceService service){this.service=service;}

    @PostMapping("/v1/operations/rebalances")
    JsonNode request(@AuthenticationPrincipal Actor actor,@RequestHeader("Idempotency-Key") String key,
                     @RequestBody JsonNode body){
        return service.request(actor,key,body);
    }
}
