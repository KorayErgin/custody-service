package studio.custody.operations;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.security.Actor;
import studio.custody.core.AssetIntentService;
import studio.custody.core.CustodyError;

@RestController
@RequestMapping("/v1/operations/asset-intents")
class AssetIntentApi {
    private final AssetIntentService service;
    AssetIntentApi(AssetIntentService service){this.service=service;}

    @PostMapping
    JsonNode create(@AuthenticationPrincipal Actor a,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){
        return service.create(a,key,b);
    }

    @GetMapping("/{id}")
    JsonNode status(@AuthenticationPrincipal Actor a,@PathVariable String id){
        return service.status(a,id);
    }

    @PostMapping("/{id}/decisions")
    JsonNode decide(@AuthenticationPrincipal Actor a,@PathVariable String id,
                    @RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){
        return service.decide(a,id,key,b);
    }
}
