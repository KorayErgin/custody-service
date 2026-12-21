package studio.custody.operations;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.core.ControlService;
import studio.custody.security.Actor;

@RestController
@RequestMapping("/v1/operations")
class ControlApi {
    private final ControlService service;
    ControlApi(ControlService service){this.service=service;}

    @GetMapping("/policy/{id}")
    Object policy(@AuthenticationPrincipal Actor a,@PathVariable String id){return service.policy(a,id);}

    @GetMapping("/receipts/{id}")
    Object receipt(@AuthenticationPrincipal Actor a,@PathVariable String id){return service.receipt(a,id);}

    @PostMapping("/cases/{id}")
    Object event(@AuthenticationPrincipal Actor a,@PathVariable String id,
        @RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return service.caseEvent(a,key,id,body);}

    @PostMapping("/stops")
    Object stop(@AuthenticationPrincipal Actor a,@RequestHeader("Idempotency-Key") String key,
        @RequestBody JsonNode body){return service.stop(a,key,body);}

    @PostMapping("/changes")
    Object change(@AuthenticationPrincipal Actor a,@RequestHeader("Idempotency-Key") String key,
        @RequestBody JsonNode body){return service.change(a,key,body);}

    @PostMapping("/changes/{id}/decisions")
    Object vote(@AuthenticationPrincipal Actor a,@PathVariable String id,
        @RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return service.decide(a,key,id,body);}
}
