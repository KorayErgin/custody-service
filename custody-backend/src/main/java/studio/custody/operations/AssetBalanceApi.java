package studio.custody.operations;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import studio.custody.security.Actor;
import studio.custody.core.BalanceQuery;
import studio.custody.core.CustodyError;

@RestController
class AssetBalanceApi {
    private final BalanceQuery service;
    AssetBalanceApi(BalanceQuery service){this.service=service;}

    @GetMapping("/v1/operations/balances")
    List<BalanceQuery.Summary> balances(@AuthenticationPrincipal Actor actor){
        return service.balances(actor);
    }
}
