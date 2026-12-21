package studio.custody.core;

import java.util.*;
import studio.custody.vault.Ripple143Intents;
import studio.custody.vault.PolicyIntentPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.vault.VaultPort.*;
import static studio.custody.core.Ledger.*;

@Component
class Dispatcher {
    private final Ledger l;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    RuntimeBoundary boundary;
    private final ObjectProvider<DispatchAuthority> authority;
    @Value("${custody.dispatch.enabled:false}") boolean enabled;
    @Value("${custody.reconcile.enabled:false}") boolean reconcileEnabled;
    boolean canReconcile(){return enabled || reconcileEnabled;}
    Dispatcher(Ledger l,ObjectProvider<DispatchAuthority> authority){this.l=l;this.authority=authority;}

    @Value("${custody.dispatch.parallelism:1}") int parallelism=1;
    @jakarta.annotation.PostConstruct void validate(){
        if(enabled && boundary==null)throw new IllegalStateException("Dispatch requires production controls");
        if(parallelism<1 || parallelism>16)throw new IllegalArgumentException("Dispatch concurrency must be 1..16");
    }

    @Scheduled(fixedDelay=1000)
    public void run(){
        if(enabled) work("READY");
    }

    @Scheduled(fixedDelay=1000,initialDelayString="${custody.reconcile.initial-delay-ms:0}")
    public void reconcile(){
        if(canReconcile()) work("UNKNOWN");
    }

    private void work(String state){
        var batch=l.db.query("""
            select * from operation where retry_at<=? and state=?
            order by retry_at,created,id limit 50
            """,new org.springframework.jdbc.core.DataClassRowMapper<>(Op.class),l.now(),state);
        handle(batch);
    }

    // Preserve order within each firm on this replica. DB state and row locks
    // remain authoritative across replicas. No worker inherits an open transaction.
    void handle(List<Op> batch){
        if(parallelism==1 || batch.size()<2){serial(batch);return;}
        Map<String,List<Op>> lanes=new LinkedHashMap<>();
        for(var op:batch)lanes.computeIfAbsent(op.firm(),k->new ArrayList<>()).add(op);
        if(lanes.size()==1){serial(batch);return;}
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(
                Math.min(parallelism,lanes.size()),Thread.ofVirtual().factory())){
            var jobs=lanes.values().stream()
                .map(group->java.util.concurrent.CompletableFuture.runAsync(()->serial(group),pool))
                .toArray(java.util.concurrent.CompletableFuture[]::new);
            java.util.concurrent.CompletableFuture.allOf(jobs).join();
        }
    }
    private void serial(List<Op> batch){
        for(var op:batch){
            try {process(op);}
            catch(RuntimeException e){defer(op,e);}
        }
    }

    // Never depend on provider availability or the dispatch switch to expire an unsent order.
    @Scheduled(initialDelay=30000,fixedDelay=5000)
    public void expire(){
        var batch=l.db.query("""
            select * from operation where state in ('PENDING','READY')
            and dispatched is null and created<=? and retry_at<=?
            order by created,id limit 200
            """,new org.springframework.jdbc.core.DataClassRowMapper<>(Op.class),l.now()-900,l.now());
        for(var op:batch){
            try{expireOnly(op);}
            catch(RuntimeException failure){defer(op,failure);}
        }
    }

    void expireOnly(Op op){
        l.verify(op);
        l.tx.executeWithoutResult(t->{
            l.lock(op.firm());
            if(l.db.update("""
                update operation set state='EXPIRED' where id=? and firm=? and state in ('PENDING','READY')
                and dispatched is null and created<=?
                """,op.id(),op.firm(),l.now()-900)==1)
                l.audit(system(op),"EXPIRED",op.id(),null);
        });
    }

    void defer(Op op,RuntimeException failure){
        String reason=failure instanceof ResponseStatusException r?CustodyError.of(r.getReason()).name():"UNAVAILABLE";
        long now=l.now(), next=now+("AUDIT_NOT_ARCHIVED".equals(reason)?2:30);
        l.tx.executeWithoutResult(t->{
            // Preserve an earlier status request committed while submit was in flight.
            l.db.update("""
                update operation set retry_at=? where id=? and
                  (state=? or (state='UNKNOWN' and ?='READY' and retry_at>?))
                """,next,op.id(),op.state(),op.state(),next);
            String code=reason!=null && reason.startsWith("ANOMALY_")?"ANOMALY":"HELD";
            l.audit(system(op),code,op.id(),reason);
        });
    }
    Actor system(Op op){return new Actor(op.firm(),"dispatcher","system","system");}
    List<Actor> checkers(Op op){
        return l.db.query("select actor,person from approval where op_id=? and digest=? order by actor",
            (rs,i)->new Actor(op.firm(),rs.getString(1),"checker",rs.getString(2)),op.id(),op.digest());
    }
    void process(Op op){
        var command=op.command();
        l.verify(op);
        boolean asset=op.kind().equals("asset");
        if(op.state().equals("UNKNOWN")){
            if(asset){
                var adapter=AssetIntentService.connector(l,op.firm(),op.network(),op.walletMode());
                receipt(op,adapter.lookup(command));
                return;
            }
            recoverMissingReceipt(op);
            requireBoundReceipt(op);
            finish(op,l.port(op).status(command));
            return;
        }
        if(op.created()<=l.now()-900){
            expireOnly(op);
            return;
        }
        if(!op.state().equals("READY")) return;
        l.archive.requireArchived(op);
        var data=l.parse(op.payload());
        boolean transfer=op.kind().equals("transfer");
        var p=asset?null:l.policy(op.firm(),op.network(),op.walletMode());
        var port=asset?null:l.port(op);
        var adapter=asset?AssetIntentService.connector(l,op.firm(),op.network(),op.walletMode()):null;
        var q=transfer?port.quote(op.firm(),op.wallet(),op.network(),p.alias(),op.amount()):null;
        var b=transfer?port.balance(op.firm(),op.wallet(),op.network()):null;
        var auth=authority.getIfAvailable();
        var approvals=checkers(op);
        require(auth!=null && auth.active(op.creator()),403,"MAKER_INACTIVE");
        boolean remote="RIPPLE_POLICY".equals(data.path("approvalSource").asText());
        require(remote==l.ripple,409,"POLICY_CHANGED");
        var intent=remote && !asset?port.policyIntents():null;
        if(remote){
            require(approvals.isEmpty() && (asset || intent!=null),503,"POLICY_UNAVAILABLE");
        }else if(transfer || asset){
            Set<String> actors=new HashSet<>(), people=new HashSet<>();
            actors.add(op.maker()); people.add(op.person());
            require(approvals.size()==2,403,"APPROVALS");
            for(var a:approvals) require(actors.add(a.actor()) && people.add(a.person()) && auth.active(a),403,"CHECKER");
        }
        UUID domain=intent==null?null:intent.domain(command);
        // Commit UNKNOWN before any external write. Recovery may only query by command ID.
        l.tx.executeWithoutResult(t->{
            if(boundary!=null)boundary.verify();
            require(!l.lock(op.firm()),409,"FROZEN");
            ControlService.client(l.db,op.creator());
            for(var checker:approvals)ControlService.client(l.db,checker);
            ControlService.guard(l,op.firm(),op.network(),op.walletMode(),asset?"":op.wallet(),
                asset?op.wallet():NETWORKS.get(op.network()),transfer);
            // A platform lock can take longer than the remaining lifetime of a role grant.
            require(auth.active(op.creator()),403,"MAKER_INACTIVE");
            for(var checker:approvals)require(auth.active(checker),403,"CHECKER");
            require(op.equals(l.get(op.firm(),op.id(),op.kind())) && op.created()>l.now()-900
                && approvals.equals(checkers(op)),409,"STALE");
            if(asset)AssetIntentService.recheck(l,op,data);
            else {
                AssetIntentService.guardNative(l,op.firm(),op.network(),op.walletMode());
                require(p.equals(l.policy(op.firm(),op.network(),op.walletMode()))
                && p.revision()==data.path("policyRevision").asLong()
                && (!"hot".equals(op.walletMode()) || l.policy(op.firm(),op.network()).revision()
                    ==data.path("platformRevision").asLong()),409,"STALE");
            }
            if(transfer){
                l.quote(q,op.firm(),op.network(),op.wallet(),data.path("destination").asText(),op.amount(),p);
                require(q.address().equals(data.path("address").asText()) && q.revision()==data.path("revision").asLong()
                    && q.fee().equals(op.fee()),409,"QUOTE_CHANGED");
                l.risk(op.firm(),op.network(),p,op.amount().add(op.fee()),op.id(),op.walletMode());
                DailyBooks.guard(l,op.wallet());
                BehaviorRisk.check(l,op.firm(),op.network(),op.wallet(),op.maker(),op.amount().add(op.fee()),op.id(),
                    q.address(),q.revision(),data.path("riskProfile").asText("default-v1"),op.walletMode());
                var source=l.source(op);
                if(data.has("targetWallet")){
                    var expected=new RebalanceService.Route(data.path("targetWallet").asText(),q.address(),
                        data.path("routeRevision").asLong());
                    RebalanceService.validate(l,source,expected,q.address());
                    require(l.db.queryForObject("""
                        select count(*) from rebalance_order where firm=? and operation_id=? and target_wallet=?
                        """,Integer.class,op.firm(),op.id(),expected.target())==1,409,"REBALANCE_ROUTE");
                } else RebalanceService.requireExternal(l,source,q.address());
                ControlService.funds(l,source,op.amount().add(op.fee()),l.available(source,b),q.address(),op.id());
            }
            if(intent!=null){
                var control=AssetIntentService.control(l,op.firm(),op.network(),op.walletMode(),NETWORKS.get(op.network()));
                require(control!=null && control.enabled() && domain!=null && domain.toString().equals(control.domain()),
                    409,"INTENT_UNCONFIRMED");
                l.db.update("insert into policy_dispatch(operation_id,domain_id,request_id,command_digest) values(?,?,?,?)",
                    op.id(),domain.toString(),Ripple143Intents.key(command).toString(),op.digest());
            }
            l.db.update("update operation set state='UNKNOWN',dispatched=?,baseline=?,retry_at=? where id=?",
                l.now(),transfer?b.version():null,l.now()+60,op.id());
            l.audit(system(op),"DISPATCH",op.id(),op.digest());
        });
        if(asset){
            try{receipt(op,adapter.create(command));}
            catch(RuntimeException unknown){throw CustodyError.exception(503,"INTENT_UNKNOWN");}
        } else if(remote){
            PolicyIntentPort.Receipt accepted;
            try{accepted=intent.initiate(command,domain);}
            catch(PolicyIntentPort.Conflict conflict){throw holdReceipt(op);}
            try{
                require(accepted!=null && command.equals(accepted.command()) && domain.equals(accepted.domain())
                    && Ripple143Intents.key(command).equals(accepted.verifiedRequest()),409,"INTENT_UNCONFIRMED");
            }catch(RuntimeException invalid){
                throw holdReceipt(op);
            }
            saveReceipt(op,domain,"POLICY_INTENT_RECEIVED");
            // Receipt is not execution. Keep the reservation until independent status evidence.
        } else finish(op,transfer?port.submit(command):port.createWallet(command));
    }
    private void receipt(Op op,studio.custody.vault.AssetIntentPort.Receipt receipt){
        require(receipt!=null && op.command().equals(receipt.command()) && receipt.httpStatus()==202
            && receipt.requestId()!=null && receipt.requestId().toString().replace("-","").equals(op.id()),
            409,"INTENT_UNCONFIRMED");
        l.tx.executeWithoutResult(t->{
            l.lock(op.firm());
            var current=l.get(op.firm(),op.id(),"asset");
            if(!"UNKNOWN".equals(current.state()))return;
            require(current.command().equals(receipt.command()),409,"UNBOUND_RESULT");
            l.db.update("insert into intent_receipt values(?,?,?)",op.id(),receipt.requestId().toString(),l.now());
            l.db.update("update operation set state='ACCEPTED' where id=? and firm=?",op.id(),op.firm());
            l.audit(system(op),"INTENT_ACCEPTED",op.id(),op.digest());
        });
    }
    private ResponseStatusException holdReceipt(Op op){
        l.tx.executeWithoutResult(t->{
            l.lock(op.firm());
            if(l.db.queryForObject("select count(*) from policy_receipt_hold where operation_id=?",Integer.class,op.id())==0){
                l.db.update("insert into policy_receipt_hold values(?)",op.id());
                l.audit(system(op),"HELD",op.id(),"INTENT_UNCONFIRMED");
            }
        });
        return CustodyError.exception(409,"INTENT_UNCONFIRMED");
    }
    private boolean hasReceipt(Op op){
        return l.db.queryForObject("select count(*) from policy_receipt where operation_id=?",Integer.class,op.id())==1;
    }
    private void recoverMissingReceipt(Op op){
        if(!"RIPPLE_POLICY".equals(l.parse(op.payload()).path("approvalSource").asText()) || hasReceipt(op))return;
        var request=Ripple143Intents.key(op.command());
        var pins=l.db.query("""
            select p.domain_id from policy_dispatch p join vault_domain d on d.domain_id=p.domain_id
            where p.operation_id=? and p.command_digest=? and p.request_id=? and d.firm=? and d.wallet_mode=?
              and not exists(select 1 from policy_receipt_hold h where h.operation_id=p.operation_id)
            """,(r,i)->UUID.fromString(r.getString(1)),op.id(),op.digest(),request.toString(),op.firm(),op.walletMode());
        require(pins.size()==1,409,"INTENT_UNCONFIRMED");
        var domain=pins.getFirst();
        var adapter=l.port(op).policyIntents();
        require(adapter!=null,503,"POLICY_UNAVAILABLE");
        PolicyIntentPort.Recovery proof;
        try{proof=adapter.lookup(op.command(),domain,request);}
        catch(PolicyIntentPort.Conflict conflict){throw holdReceipt(op);}
        if(proof!=null && (!op.command().equals(proof.command()) || !domain.equals(proof.domain())
            || !request.equals(proof.requestId())))throw holdReceipt(op);
        require(proof!=null && proof.intentId()!=null,409,"INTENT_UNCONFIRMED");
        saveReceipt(op,domain,"POLICY_INTENT_RECOVERED");
    }
    private void saveReceipt(Op op,UUID domain,String event){
        l.tx.executeWithoutResult(t->{
            l.lock(op.firm());
            var current=l.get(op.firm(),op.id(),op.kind());
            require(current.command().equals(op.command()),409,"UNBOUND_RESULT");
            if(!hasReceipt(op)){
                require("UNKNOWN".equals(current.state()),409,"INTENT_UNCONFIRMED");
                l.db.update("insert into policy_receipt(operation_id,request_id,received_at,domain_id) values(?,?,?,?)",
                    op.id(),Ripple143Intents.key(op.command()).toString(),l.now(),domain.toString());
                l.audit(system(op),event,op.id(),op.digest());
            }
            requireBoundReceipt(current);
        });
    }
    // A missing or conflicting workflow receipt cannot be repaired by a generic status response.
    private void requireBoundReceipt(Op op){
        if(!"RIPPLE_POLICY".equals(l.parse(op.payload()).path("approvalSource").asText()))return;
        require(l.db.queryForObject("""
            select count(*) from policy_receipt p join vault_domain d on d.domain_id=p.domain_id
            left join policy_dispatch x on x.operation_id=p.operation_id
            where p.operation_id=? and d.firm=? and d.wallet_mode=?
              and (x.operation_id is null or (p.domain_id=x.domain_id and p.request_id=x.request_id and x.command_digest=?))
              and not exists(select 1 from policy_receipt_hold h where h.operation_id=p.operation_id)
            """,Integer.class,op.id(),op.firm(),op.walletMode(),op.digest())==1,409,"INTENT_UNCONFIRMED");
    }
    void finish(Op op,Result result){
        require(result!=null && op.command().equals(result.command()),409,"UNBOUND_RESULT");
        l.tx.executeWithoutResult(t->{
            l.lock(op.firm());
            var current=l.get(op.firm(),op.id(),op.kind());
            if(!current.state().equals("UNKNOWN")) return;
            require(current.command().equals(result.command()),409,"UNBOUND_RESULT");
            requireBoundReceipt(current);
            if("REJECTED".equals(result.status())){
                var proof=result.rejection();
                require("UNKNOWN".equals(op.state()) && Set.of("wallet","transfer").contains(current.kind())
                    && result.settlementVersion()==null && proof!=null && current.digest().equals(proof.commandDigest())
                    && proof.evidenceDigest()!=null && proof.evidenceDigest().matches("[0-9a-f]{64}")
                    && !proof.evidenceDigest().equals(current.digest())
                    && ("wallet".equals(current.kind())?current.baseline()==null && proof.balanceVersion()==0
                        :current.baseline()!=null && proof.balanceVersion()>=current.baseline()),409,"REJECTION_UNPROVEN");
                l.db.update("""
                    insert into final_rejection(operation_id,command_digest,evidence_digest,balance_version,recorded_at)
                    values(?,?,?,?,?)
                    """,current.id(),current.digest(),proof.evidenceDigest(),proof.balanceVersion(),l.now());
                if("transfer".equals(current.kind()))requireVersion(current.wallet(),proof.balanceVersion());
                l.db.update("update operation set state='REJECTED' where id=?",current.id());
                l.audit(system(current),"FINAL_REJECTION",current.id(),proof.evidenceDigest());
                return;
            }
            require(result.rejection()==null,409,"CONFLICTING_EVIDENCE");
            if(op.kind().equals("transfer")){
                Long version=result.settlementVersion();
                require("SETTLED".equals(result.status()) && version!=null && version>current.baseline(),409,"UNCONFIRMED");
                requireVersion(op.wallet(),version);
                DailyBooks.verifySettlement(l,op.wallet(),version);
                l.db.update("insert into settlement_record values(?,?,?)",op.id(),version,l.now());
            }else require("ACTIVE".equals(result.status()),409,"UNCONFIRMED");
            l.db.update("update operation set state=? where id=?",result.status(),op.id());
            l.audit(system(op),result.status(),op.id(),op.digest());
        });
    }

    private void requireVersion(String wallet,long version){
        l.db.update("""
            update operation set required_version=? where id=?
            and (required_version is null or required_version<?)
            """,version,wallet,version);
    }
}
