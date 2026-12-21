package studio.custody;

import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import studio.custody.vault.VaultPort.*;
import static studio.custody.Ledger.*;

@Component
class Dispatcher {
    private final Ledger l;
    private final ObjectProvider<DispatchAuthority> authority;
    @Value("${custody.dispatch.enabled:false}") boolean enabled;
    @Value("${custody.reconcile.enabled:false}") boolean reconcileEnabled;
    boolean canReconcile(){return enabled || reconcileEnabled;}
    Dispatcher(Ledger l,ObjectProvider<DispatchAuthority> authority){this.l=l;this.authority=authority;}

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
            order by retry_at,created limit 50
            """,new org.springframework.jdbc.core.DataClassRowMapper<>(Op.class),l.now(),state);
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
        String reason=failure instanceof ResponseStatusException r?r.getReason():"UNAVAILABLE";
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
        if(op.state().equals("UNKNOWN")){
            finish(op,l.port().status(command));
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
        var p=l.policy(op.firm(),op.network());
        var port=l.port();
        var q=transfer?port.quote(op.firm(),op.wallet(),op.network(),p.alias(),op.amount()):null;
        var b=transfer?port.balance(op.firm(),op.wallet(),op.network()):null;
        var auth=authority.getIfAvailable();
        var approvals=checkers(op);
        require(auth!=null && auth.active(op.creator()),403,"MAKER_INACTIVE");
        if(transfer){
            Set<String> actors=new HashSet<>(), people=new HashSet<>();
            actors.add(op.maker()); people.add(op.person());
            require(approvals.size()==2,403,"APPROVALS");
            for(var a:approvals) require(actors.add(a.actor()) && people.add(a.person()) && auth.active(a),403,"CHECKER");
        }
        // Commit UNKNOWN before any external write. Recovery may only query by command ID.
        l.tx.executeWithoutResult(t->{
            require(!l.lock(op.firm()),409,"FROZEN");
            require(op.equals(l.get(op.firm(),op.id(),op.kind())) && op.created()>l.now()-900
                && approvals.equals(checkers(op)) && p.equals(l.policy(op.firm(),op.network()))
                && p.revision()==data.path("policyRevision").asLong(),409,"STALE");
            if(transfer){
                l.quote(q,op.firm(),op.network(),op.wallet(),data.path("destination").asText(),op.amount(),p);
                require(q.address().equals(data.path("address").asText()) && q.revision()==data.path("revision").asLong()
                    && q.fee().equals(op.fee()),409,"QUOTE_CHANGED");
                l.risk(op.firm(),op.network(),p,op.amount().add(op.fee()),op.id());
                BehaviorRisk.check(l,op.firm(),op.network(),op.wallet(),op.maker(),op.amount().add(op.fee()),op.id());
                l.available(l.wallet(op.firm(),op.wallet(),op.network()),b);
            }
            l.db.update("update operation set state='UNKNOWN',dispatched=?,baseline=?,retry_at=? where id=?",
                l.now(),transfer?b.version():null,l.now()+60,op.id());
            l.audit(system(op),"DISPATCH",op.id(),op.digest());
        });
        finish(op,transfer?port.submit(command):port.createWallet(command));
    }
    void finish(Op op,Result result){
        require(result!=null && op.command().equals(result.command()),409,"UNBOUND_RESULT");
        l.tx.executeWithoutResult(t->{
            l.lock(op.firm());
            var current=l.get(op.firm(),op.id(),op.kind());
            if(!current.state().equals("UNKNOWN")) return;
            require(current.command().equals(result.command()),409,"UNBOUND_RESULT");
            if("REJECTED".equals(result.status())){
                var proof=result.rejection();
                require("UNKNOWN".equals(op.state()) && "transfer".equals(current.kind())
                    && result.settlementVersion()==null && proof!=null && current.digest().equals(proof.commandDigest())
                    && proof.evidenceDigest()!=null && proof.evidenceDigest().matches("[0-9a-f]{64}")
                    && !proof.evidenceDigest().equals(current.digest())
                    && current.baseline()!=null && proof.balanceVersion()>=current.baseline(),409,"REJECTION_UNPROVEN");
                l.db.update("""
                    insert into final_rejection(operation_id,command_digest,evidence_digest,balance_version,recorded_at)
                    values(?,?,?,?,?)
                    """,current.id(),current.digest(),proof.evidenceDigest(),proof.balanceVersion(),l.now());
                requireVersion(current.wallet(),proof.balanceVersion());
                l.db.update("update operation set state='REJECTED' where id=?",current.id());
                l.audit(system(current),"FINAL_REJECTION",current.id(),proof.evidenceDigest());
                return;
            }
            require(result.rejection()==null,409,"CONFLICTING_EVIDENCE");
            if(op.kind().equals("transfer")){
                Long version=result.settlementVersion();
                require("SETTLED".equals(result.status()) && version!=null && version>current.baseline(),409,"UNCONFIRMED");
                requireVersion(op.wallet(),version);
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
