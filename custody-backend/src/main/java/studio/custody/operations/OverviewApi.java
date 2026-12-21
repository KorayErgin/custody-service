package studio.custody.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import studio.custody.core.*;
import studio.custody.security.Actor;

/** Single-platform, bounded, read-only snapshot. Never serialize provider payloads or signing data. */
@RestController
@RequestMapping("/v1/operations")
class OverviewApi {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final BalanceQuery balances;
    private final NodeHealth nodes;
    private final Clock clock;
    private final boolean demo;
    OverviewApi(JdbcTemplate db,ObjectMapper json,BalanceQuery balances,NodeHealth nodes,Clock clock,Environment env){
        this.db=db; this.json=json; this.balances=balances; this.nodes=nodes; this.clock=clock;
        demo=env.matchesProfiles("demo") && !env.matchesProfiles("prod");
    }
    record Network(String network,String asset,int decimals){}
    private static final Map<String,Integer> PRECISION=Map.of("BTC",8,"DOGE",8,"ETH",18,"AVAX",18,"SOL",9,"LTC",8,"ADA",6);
    List<Map<String,Object>> rows(String sql,Object... args){
        return db.query(sql,(rs,i)->{
            var row=new LinkedHashMap<String,Object>();
            var meta=rs.getMetaData();
            for(int j=1;j<=meta.getColumnCount();j++){
                String key=meta.getColumnLabel(j).toLowerCase(Locale.ROOT);
                row.put(key,key.endsWith("_atomic")?rs.getString(j):rs.getObject(j));
            }
            if(row.containsKey("network") && !row.containsKey("asset"))
                row.put("asset",Ledger.NETWORKS.getOrDefault(Objects.toString(row.get("network"),""),""));
            if(row.containsKey("available_atomic") && row.get("available_atomic")==null)
                row.put("units_atomic",null);
            if(row.containsKey("payload")){
                try{
                    var command=json.readTree((String)row.remove("payload"));
                    row.put("destination",command.path("destination").asText(""));
                    if(command.has("targetWallet"))row.put("target_wallet",command.path("targetWallet").asText());
                }
                catch(Exception malformed){throw CustodyError.exception(409,"INTEGRITY");}
            }
            return row;
        },args);
    }

    private String platform(String f){return demo && f.equals("atlas")?"Atlas Trading":f;}

    @GetMapping("/overview")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> overview(@AuthenticationPrincipal Actor actor){
        if(!Set.of("risk","maker","checker").contains(actor.role()))throw CustodyError.exception(403,"ROLE");
        String f=actor.firm();
        long now=clock.instant().getEpochSecond();
        var out=new LinkedHashMap<String,Object>();
        out.put("demo",demo);
        out.put("platform",platform(f));
        out.put("observed_at",now);
        out.put("role",actor.role());
        if("checker".equals(actor.role()))return out;
        if("maker".equals(actor.role())){
            out.put("networks",db.query("select network from policy where firm=? order by network",(r,i)->{
                String n=r.getString(1), ticker=Ledger.NETWORKS.get(n);
                return new Network(n,ticker,PRECISION.get(ticker));
            },f));
            out.put("wallets",rows("select id,network,wallet_mode as mode,state from operation where firm=? and kind='wallet' order by created desc,id limit 500",f));
        }else{
        var health=nodes.nodes(actor);
        out.put("networks",health.stream().map(n->n.network()).filter(Ledger.NETWORKS::containsKey).map(n->{
            String ticker=Ledger.NETWORKS.get(n);
            return new Network(n,ticker,PRECISION.get(ticker));
        }).toList());
        out.put("balances",balances.balances(actor));
        out.put("nodes",health);
        out.put("wallets",records(f,now,"wallets",0,500,"_"));
        }
        out.put("routes",rows("""
            select s.id as wallet,t.id as target_wallet,s.wallet_mode as mode,t.wallet_mode as target_mode,s.network
            from rebalance_route r join operation s on s.firm=r.firm and s.id=r.source_wallet
            join operation t on t.firm=r.firm and t.id=r.target_wallet
            where r.firm=? and s.kind='wallet' and t.kind='wallet' and s.state='ACTIVE' and t.state='ACTIVE'
              and s.network=t.network and s.wallet_mode<>t.wallet_mode order by s.network,s.id limit 500
            """,f));
        if("risk".equals(actor.role()))out.put("transfers",records(f,now,"transfers",0,500,"_"));
        out.put("assets",rows("""
            select a.network,a.wallet_mode as mode,a.asset,a.enabled,exists(
              select 1 from pending_asset_change c where c.firm=a.firm and c.network=a.network
                and c.wallet_mode=a.wallet_mode and c.asset=a.asset) as pending
            from asset_control a where a.firm=? order by a.network,a.asset,a.wallet_mode limit 500
            """,f));
        if("maker".equals(actor.role()))return out;
        out.put("intents",records(f,now,"intents",0,200,"_"));
        out.put("alerts",records(f,now,"alerts",0,300,"_"));
        out.put("events",records(f,now,"events",0,200,"_"));
        out.put("reconciliations",records(f,now,"reconciliations",0,200,"_"));
        return out;
    }

    @GetMapping("/desk")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> desk(@AuthenticationPrincipal Actor actor){
        if(!Set.of("risk","maker","checker").contains(actor.role()))throw CustodyError.exception(403,"ROLE");
        String f=actor.firm();
        if(!"risk".equals(actor.role())){
            var view=new LinkedHashMap<String,Object>();
            long now=clock.instant().getEpochSecond();
            view.put("platform",platform(f));
            view.put("role",actor.role());
            view.put("observed_at",now);
            view.put("frozen",db.queryForObject("select frozen from tenant where firm=?",Boolean.class,f));
            if("checker".equals(actor.role())){
                var todo=new DeskQueries(this,db,f,now).unfreezes();
                var changes=rows("""
                    select id,kind,target,setting as "value",reason,state,created,maker,digest,base,created+900 as expires_at,
                    (select count(*) from ops_vote v where v.change_id=c.id) as approvals
                    from ops_change c where firm=? and state='PENDING' and created>? order by created,id limit 500
                    """,f,now-900);
                for(var row:changes){
                    var item=new LinkedHashMap<>(row);
                    item.put("kind","change");
                    item.put("summary",row.get("kind")+" · "+row.get("target")+" → "+row.get("value")+" · "+row.get("reason"));
                    todo.add(item);
                }
                view.put("approvals",todo);
                view.put("changes",changes);
            }
            return view;
        }
        var out=new DeskQueries(this,db,f,clock.instant().getEpochSecond())
            .snapshot(balances.balances(actor),nodes.nodes(actor));
        out.put("platform",platform(f));
        out.put("role",actor.role());
        ControlService.enrich(db,f,out);
        return out;
    }

    @GetMapping("/history/{kind}/{page}/{q}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> history(@AuthenticationPrincipal Actor actor,
            @PathVariable String kind,@PathVariable int page,@PathVariable String q){
        if(!"risk".equals(actor.role()))throw CustodyError.exception(403,"ROLE");
        if(page<0 || page>99999 || !q.matches("[a-zA-Z0-9._-]{1,64}"))
            throw CustodyError.exception(400,"FIELDS");
        var found=records(actor.firm(),clock.instant().getEpochSecond(),kind,page*50,51,q);
        return Map.of("platform",platform(actor.firm()),"more",found.size()>50,"rows",found.subList(0,Math.min(found.size(),50)));
    }

    // SQL identifiers only come from the fixed table below. Match substrings literally.
    private record Query(String sql,String order,String fields){}
    private List<Map<String,Object>> records(String f,long now,String kind,int offset,int limit,String term){
        Query query=switch(kind){
            case "wallets" -> new Query("""
            select w.id,w.network,w.wallet_mode as mode,w.state,w.created,w.balance_observed as observed_at,
                w.units as units_atomic, coalesce(r.held,0) as reserved_atomic,
                case when w.state='ACTIVE' and w.balance_observed between ? and ?
                    and w.balance_version>=0 and (w.required_version is null or w.balance_version>=w.required_version)
                    and w.units>=coalesce(r.held,0) then w.units-coalesce(r.held,0) end as available_atomic
            from operation w left join (
                select wallet,sum(amount+fee) held from operation where firm=? and kind='transfer'
                    and state not in ('SETTLED','REJECTED','EXPIRED') group by wallet
            ) r on r.wallet=w.id
            where w.firm=? and w.kind='wallet'
            ""","w.created desc,w.id","w.id w.network w.wallet_mode w.state");
            case "transfers" -> new Query("""
            select id,network,wallet_mode as mode,state,amount as amount_atomic,fee as fee_atomic,wallet,
                created,digest,payload from operation where firm=? and kind='transfer'
            ""","created desc,id","id network wallet_mode state wallet digest");
            case "intents" -> new Query("""
            select o.id,o.network,o.wallet_mode as mode,c.asset,c.action,o.state,o.created
            from operation o join asset_change c on o.id=c.operation_id and o.firm=c.firm
            where o.firm=? and o.kind='asset'
            ""","o.created desc,o.id","o.id o.network o.wallet_mode c.asset c.action o.state");
            case "alerts" -> new Query("""
            select a.id,a.code,a.ref,a.created,a.acked_at,e.reason,o.network,o.wallet_mode as mode
            from ops_alert a left join audit_event e on e.firm=a.firm and a.source_key='audit/'||e.seq
            left join operation o on a.firm=o.firm and a.ref=o.id
            where a.firm=?
            ""","case when a.acked_at is null then 0 else 1 end,a.created desc,a.id","a.id a.code a.ref e.reason o.network o.wallet_mode");
            case "events" -> new Query("""
            select * from (
            select row_number() over(order by e.seq) as seq,actor,action_code,ref,reason,ts
            from audit_event e where firm=?) ranked
            ""","seq desc","actor action_code ref reason");
            case "reconciliations" -> new Query("""
            select id,kind,network,digest,dispatched,retry_at from operation
            where firm=? and state='UNKNOWN'
            ""","dispatched,id","id kind network digest");

            default -> throw CustodyError.exception(400,"FIELDS");
        };
        var args=new ArrayList<Object>();
        if(kind.equals("wallets"))Collections.addAll(args,now-30,now,f);
        args.add(f);
        String filter="";
        if(!"_".equals(term)){
            var clauses=new StringJoiner(" or ",kind.equals("events")?" where (":" and (",")");
            for(String field:query.fields().split(" ")){
                clauses.add("lower("+field+") like ? escape '!'");
                args.add("%"+term.toLowerCase(Locale.ROOT).replace("_","!_")+"%");
            }
            filter=clauses.toString();
        }
        Collections.addAll(args,limit,offset);
        return rows(query.sql()+filter+" order by "+query.order()+" limit ? offset ?",args.toArray());
    }
}
