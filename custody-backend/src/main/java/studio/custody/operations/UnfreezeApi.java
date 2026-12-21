package studio.custody.operations;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.security.Actor;
import studio.custody.core.UnfreezeService;
import studio.custody.core.CustodyError;

@RestController
@RequestMapping("/v1/unfreeze-requests")
class UnfreezeApi {
    private final UnfreezeService service;
    UnfreezeApi(UnfreezeService service){this.service=service;}

    @GetMapping("/{id}")
    JsonNode status(@AuthenticationPrincipal Actor a,@PathVariable String id){
        return service.status(a,id);
    }

    @PostMapping
    JsonNode create(@AuthenticationPrincipal Actor a,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        return service.create(a,key,body);
    }

    @PostMapping("/{id}/decisions")
    JsonNode decide(@AuthenticationPrincipal Actor a,@PathVariable String id,
            @RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        return service.decide(a,id,key,body);
    }
}
