package studio.custody.operations;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.security.Actor;
import studio.custody.core.NodeHealth;
import studio.custody.core.CustodyError;

@RestController
@RequestMapping("/v1/operations")
class NodeSyncApi {
    private final NodeHealth service;
    NodeSyncApi(NodeHealth service){this.service=service;}

    @GetMapping("/errors")
    List<CustodyError.Body> errors(@AuthenticationPrincipal Actor a){
        return service.errors(a);
    }

    @GetMapping("/nodes")
    List<NodeHealth.Sync> nodes(@AuthenticationPrincipal Actor a){
        return service.nodes(a);
    }
}
