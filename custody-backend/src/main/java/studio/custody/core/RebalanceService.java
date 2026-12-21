package studio.custody.core;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import studio.custody.security.Actor;
import static studio.custody.core.Ledger.*;

/** An internal move is an ordinary reserved transfer with an extra, immutable target binding. */
@Service
public class RebalanceService {
    private final Ledger l;
    RebalanceService(Ledger l){this.l=l;}
    record Route(String target,String address,long revision){}

    static Route route(Ledger l,String firm,String source){
        var routes=l.db.query("""
            select target_wallet,target_address,revision from rebalance_route where firm=? and source_wallet=?
            """,(rs,i)->new Route(rs.getString(1),rs.getString(2),rs.getLong(3)),firm,source);
        require(routes.size()==1,409,"REBALANCE_ROUTE");
        return routes.getFirst();
    }

    // Only the rebalance path binds the destination wallet and protects its asset lifecycle.
    static void requireExternal(Ledger l,Op source,String address){
        require(l.db.queryForObject("""
            select count(*) from rebalance_route r join operation t
              on t.firm=r.firm and t.id=r.target_wallet
            where r.firm=? and t.network=? and lower(r.target_address)=lower(?)
            """,Integer.class,source.firm(),source.network(),address)==0,409,"REBALANCE_ROUTE");
    }

    static void validate(Ledger l,Op source,Route expected,String address){
        var current=route(l,source.firm(),source.id());
        require(expected.equals(current) && current.address().equals(address),409,"REBALANCE_ROUTE");
        var target=l.wallet(source.firm(),current.target(),source.network());
        require(!target.walletMode().equals(source.walletMode()),409,"REBALANCE_ROUTE");
        ControlService.guard(l,target.firm(),target.network(),target.walletMode(),target.id(),NETWORKS.get(target.network()),false);
        l.policy(target.firm(),target.network(),target.walletMode());
        AssetIntentService.guardNative(l,target.firm(),target.network(),target.walletMode());
        DailyBooks.guard(l,target.id());
    }

    public JsonNode request(Actor actor,String key,JsonNode body){
        require("maker".equals(actor.role()),403,"ROLE");
        require(body.isObject() && body.size()==3 && body.path("wallet").isTextual()
            && body.path("target_wallet").isTextual() && body.path("amount_atomic").isTextual()
            && body.get("wallet").textValue().matches("[a-f0-9]{32}")
            && body.get("target_wallet").textValue().matches("[a-f0-9]{32}")
            && body.get("amount_atomic").textValue().matches("[1-9][0-9]{0,34}"),400,"FIELDS");
        return l.write(actor,key,"rebalance",body,()->{
            var source=l.get(actor.firm(),body.get("wallet").asText(),"wallet");
            var route=route(l,actor.firm(),source.id());
            require(route.target().equals(body.get("target_wallet").asText()),409,"REBALANCE_ROUTE");
            var policy=l.policy(actor.firm(),source.network(),source.walletMode());
            var order=l.json.createObjectNode().put("network",source.network()).put("wallet",source.id())
                .put("amount_atomic",body.get("amount_atomic").textValue()).put("destination",policy.alias());
            return l.prepare(actor,order,true,route);
        });
    }
}
