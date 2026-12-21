package studio.custody.operations;

import java.math.BigInteger;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import studio.custody.core.BalanceQuery;
import studio.custody.core.NodeHealth;

/** No remote calls and no global queue totals. Read within one repeatable-read snapshot. */
final class DeskQueries {
    private final OverviewApi api;
    private final JdbcTemplate db;
    private final String firm;
    private final long now;

    DeskQueries(OverviewApi api,JdbcTemplate db,String firm,long now){
        this.api=api; this.db=db; this.firm=firm; this.now=now;
    }

    Map<String,Object> snapshot(List<BalanceQuery.Summary> balances,List<NodeHealth.Sync> nodes){
        var out=new LinkedHashMap<String,Object>();
        out.put("frozen",db.queryForObject("select frozen from tenant where firm=?",Boolean.class,firm));
        out.put("observed_at",now);
        out.put("approvals",approvals());
        out.put("access",api.rows("""
            select actor,role_name,active_until from platform_identity where firm=?
            order by active_until desc,actor limit 200
            """,firm));
        out.put("policies",api.rows("""
            select network,'cold' as mode,alias,single_limit as single_atomic,day_limit as daily_atomic,per_minute,revision
            from policy where firm=?
            union all
            select network,'hot' as mode,alias,single_limit,day_limit,per_minute,revision
            from hot_policy where firm=? order by network,mode limit 100
            """,firm,firm));
        out.put("risk_profiles",api.rows("""
            select network,revision,actor_max,split_count,median_multiple,mad_multiple,min_samples,protect_destination
            from risk_profile where firm=? order by network limit 100
            """,firm));
        out.put("addresses",api.rows("""
            select w.network,w.wallet_mode as mode,r.source_wallet,r.target_wallet,r.revision
            from rebalance_route r join operation w on w.firm=r.firm and w.id=r.source_wallet
            where r.firm=? order by w.network,r.source_wallet limit 200
            """,firm));
        out.put("books",api.rows("""
            select w.network,w.id as wallet,w.wallet_mode as mode,r.business_day,
                case when s.wallet is null then 'NO_SCOPE' else coalesce(r.reason,'NO_RESULT') end as status,
                r.expected as expected_atomic,r.actual as actual_atomic,(r.actual-r.expected) as difference_atomic,
                x.units as platform_atomic,y.units as chain_atomic,
                case when x.units is null or y.units is null or r.provider_version is null then 'MISSING'
                  when x.cut_version<>r.provider_version or y.cut_version<>r.provider_version then 'CUT_CONFLICT'
                  when r.reason='MATCH' and r.expected=x.units and r.expected=y.units and r.actual=r.expected then 'MATCH'
                  else 'REVIEW' end as comparison,
                r.checked_at from operation w left join book_scope s on s.wallet=w.id
                left join book_result r on r.wallet=w.id
                left join custody_close x on x.wallet=w.id and x.business_day=r.business_day and x.source_name='PLATFORM'
                left join custody_close y on y.wallet=w.id and y.business_day=r.business_day and y.source_name='CHAIN'
            where w.firm=? and w.kind='wallet' and w.state='ACTIVE'
            order by case when r.reason='MATCH' then 1 else 0 end,r.business_day desc,w.id limit 200
            """,firm));
        out.put("fees",api.rows("""
            select o.network,o.wallet_mode as mode,o.id,o.state,o.fee as quoted_atomic,
                d.actual_fee as actual_atomic,(d.actual_fee-o.fee) as difference_atomic,o.created
            from operation o left join book_debit d on d.operation_id=o.id and d.wallet=o.wallet
            where o.firm=? and o.kind='transfer' order by o.created desc,o.id limit 100
            """,firm));
        out.put("blockchain",api.rows("""
            select o.id,o.network,o.wallet_mode as mode,o.state,o.dispatched,
                s.settlement_version,s.recorded_at,v.entity_kind,v.entity_id,
                c.tx_hash,c.block_height,c.confirmations,c.observed_at,
                case when c.observed_at between ? and ? then c.finality else 'UNKNOWN' end as finality
            from operation o left join settlement_record s on s.operation_id=o.id
                left join vault_reference v on v.operation_id=o.id and v.firm=o.firm
            left join chain_observation c on c.operation_id=o.id and c.firm=o.firm
            where o.firm=? and o.kind='transfer'
            order by o.created desc,o.id,v.entity_kind,v.entity_id,v.domain_id limit 200
            """,now-120,now,firm));
        out.put("integrations",api.rows("""
            select i.event_id,i.kind,i.seq,i.received_ms,e.action_code,o.attempts,o.sent_ms
            from vault_domain d join bridge_inbox i on i.domain_id=d.domain_id
            left join bridge_effect e on e.domain_id=i.domain_id and e.event_id=i.event_id
            left join bridge_outbox o on o.domain_id=i.domain_id and o.event_id=i.event_id and o.route_firm=d.firm
            where d.firm=? order by i.received_ms desc,i.event_id,i.domain_id limit 100
            """,firm));
        out.put("telemetry",api.rows("""
            select component,metric,reading,unit,case when observed_at<=? and observed_at>=?-ttl_seconds
                then status else 'STALE' end as status,observed_at from system_observation
            where firm=? order by component,metric limit 300
            """,now,now,firm));
        out.put("health",health(nodes));
        out.put("liquidity",liquidity(balances));
        return out;
    }

    private ArrayList<Map<String,Object>> approvals(){
        var pending=new ArrayList<>(api.rows("""
            select o.kind,o.id,o.state,o.digest,o.maker,o.created,'RIPPLE_POLICY' as authority,
                o.network,o.wallet_mode as mode,o.wallet,o.amount as amount_atomic,o.fee as fee_atomic,
                c.action,c.asset as intent_asset,o.payload
            from operation o left join asset_change c on c.operation_id=o.id and c.firm=o.firm
            where o.firm=? and o.kind in ('transfer','asset','wallet') and
                (o.state in ('PENDING','UNKNOWN','READY') or (o.kind='asset' and o.state='ACCEPTED'
                 and not exists(select 1 from asset_resolution ar where ar.operation_id=o.id)))
            order by o.created desc,o.id limit 200
            """,firm));
        for(var row:pending){
            String title=row.get("network")+" · "+row.get("mode")+" · ";
            row.put("summary",title+("wallet".equals(row.get("kind"))?"Cüzdan oluşturma":"asset".equals(row.get("kind"))
                ?row.get("action")+" "+row.get("intent_asset")
                :row.get("wallet")+" → "+row.getOrDefault("target_wallet",row.get("destination"))
                 +" · "+row.get("amount_atomic")+" + "+row.get("fee_atomic")+" atomik"));
        }
        pending.addAll(unfreezes());
        return pending;
    }

    List<Map<String,Object>> unfreezes(){
        return api.rows("""
            select 'unfreeze' as kind,u.id,u.state,u.digest,u.requester as maker,u.created,u.created+900 as expires_at,
                (select count(*) from unfreeze_vote v where v.request_id=u.id) as approvals,
                'Platform dondurmasını kaldır' as summary
            from unfreeze_request u where u.firm=? and u.state='PENDING' and u.created>?
            order by u.created,u.id limit 100
            """,firm,now-900);
    }

    private List<Map<String,Object>> health(List<NodeHealth.Sync> nodes){
        var list=new ArrayList<Map<String,Object>>();
        // Quarantine payloads have no trustworthy tenant binding. Never expose their global count.
        list.add(Map.of("component","Karantina","status","Platform kapsamı yok"));
        list.add(Map.of("component","Kafka · bekleyen yayın","count",db.queryForObject(
            "select count(*) from bridge_outbox where route_firm=? and sent_ms is null",Long.class,firm)));
        list.add(Map.of("component","SIEM · teslim kaydı eksik","count",db.queryForObject("""
            select count(*) from ops_alert a left join siem_delivery d on d.alert_id=a.id
            where a.firm=? and d.delivered_at is null
            """,Long.class,firm)));
        for(var node:nodes)list.add(Map.of("component",node.network(),"status",node.status()));
        return list;
    }

    private List<Map<String,Object>> liquidity(List<BalanceQuery.Summary> balances){
        var rows=api.rows("""
            select p.network,coalesce(sum(o.amount),0) as settled_24h_atomic,coalesce(sum(o.fee),0) as quoted_24h_atomic
            from policy p left join operation o on o.firm=p.firm and o.network=p.network
                and o.kind='transfer' and o.state='SETTLED' and o.wallet_mode='hot' and o.dispatched between ? and ?
                and not exists (select 1 from rebalance_order r where r.firm=o.firm and r.operation_id=o.id)
            where p.firm=? group by p.network order by p.network limit 100
            """,now-86400,now,firm);
        Map<String,Integer> targets=new HashMap<>();
        db.query("select target,setting from active_control where firm=? and kind='HOT_TARGET'",
            (org.springframework.jdbc.core.RowCallbackHandler)r->targets.put(r.getString(1),Integer.valueOf(r.getString(2))),firm);
        for(var row:rows){
            for(var b:balances)if(b.network().equals(row.get("network"))){
                row.put(b.mode()+"_atomic",b.units_atomic());
                row.put(b.mode()+"_available_atomic",b.available_atomic());
            }
            // Only compare current free hot units to past volume. Never infer an approved target.
            String hot=(String)row.get("hot_available_atomic");
            Integer percent=targets.get(row.get("network"));
            String cold=(String)row.get("cold_available_atomic");
            if(percent!=null && hot!=null && cold!=null){
                var h=new BigInteger(hot);
                var delta=h.add(new BigInteger(cold)).multiply(BigInteger.valueOf(percent)).divide(BigInteger.valueOf(100)).subtract(h);
                row.put("target_percent",percent);
                row.put("suggested_atomic",delta.abs().toString());
                row.put("direction",delta.signum()==0?"Dengede":delta.signum()>0?"Soğuk → Sıcak":"Sıcak → Soğuk");
            }
            var past=new BigInteger((String)row.get("settled_24h_atomic"))
                .add(new BigInteger((String)row.get("quoted_24h_atomic")));
            row.put("review",hot==null?"Güncel sıcak bakiye yok":past.signum()==0?"Çıkış örneği yok":
                new BigInteger(hot).compareTo(past)<0?"Sıcak rezervi incele":"Son 24 saatlik çıkışı karşılıyor");
        }
        return rows;
    }
}
