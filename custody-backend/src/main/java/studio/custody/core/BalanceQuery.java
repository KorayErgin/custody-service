package studio.custody.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import studio.custody.security.Actor;

/** Operational snapshot only. Authorization to spend still requires a live balance. */
@org.springframework.stereotype.Service
public class BalanceQuery {
    private final Ledger ledger;

    BalanceQuery(Ledger ledger){this.ledger=ledger;}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Summary(String network,String asset,String mode,long active_wallets,long stale_wallets,
                   String units_atomic,String reserved_atomic,String available_atomic,
                   Long oldest_observed_at,String warning){}

    public List<Summary> balances(Actor actor){
        Ledger.require("risk".equals(actor.role()),403,"ROLE");
        long now=ledger.now();
        // A single statement sees reservations and their source wallets in the same snapshot.
        // Group reservations first so multiple transfers never multiply a wallet's balance.
        return ledger.db.query("""
            select w.network,w.wallet_mode,count(*) as wallets,
                sum(case when w.balance_observed between ? and ?
                    and w.balance_version>=0
                    and (w.required_version is null or w.balance_version>=w.required_version)
                    and w.units>=coalesce(r.held,0) then 0 else 1 end) as stale,
                sum(w.units) as total_units,coalesce(sum(r.held),0) as reserved,
                case when count(w.balance_observed)=count(*) then min(w.balance_observed) end as oldest,
                coalesce(sum(r.invalid),0) as invalid_rows
            from operation w
            left join (
                select firm,wallet,sum(amount+fee) as held,
                    sum(case when amount<=0 or fee<0 then 1 else 0 end) as invalid
                from operation where firm=? and kind='transfer'
                    and state not in ('SETTLED','REJECTED','EXPIRED')
                group by firm,wallet
            ) r on r.firm=w.firm and r.wallet=w.id
            where w.firm=? and w.kind='wallet' and w.state='ACTIVE'
            group by w.network,w.wallet_mode
            order by w.network,w.wallet_mode
            """,(rs,i)->{
                var network=rs.getString("network");
                var asset=Ledger.NETWORKS.get(network);
                Ledger.require(asset!=null && rs.getLong("invalid_rows")==0,409,"INTEGRITY");
                long stale=rs.getLong("stale");
                var units=stale==0?rs.getBigDecimal("total_units").toBigIntegerExact():null;
                var held=rs.getBigDecimal("reserved").toBigIntegerExact();
                return new Summary(network,asset,rs.getString("wallet_mode"),rs.getLong("wallets"),stale,
                    units==null?null:units.toString(),held.toString(),units==null?null:units.subtract(held).toString(),
                    rs.getObject("oldest",Long.class),stale==0?null:"BALANCE_STALE");
            },now-30,now,actor.firm(),actor.firm());
    }
}
