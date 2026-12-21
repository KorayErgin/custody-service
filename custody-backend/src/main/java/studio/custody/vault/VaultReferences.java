package studio.custody.vault;

import java.util.Objects;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Only the authenticated provider adapter may register verified references.
 * Never accept a binding from an API caller or the RabbitMQ message itself. */
@Component
public final class VaultReferences {
    public enum Kind { ACCOUNT, INTENT, TRANSFER, TRANSACTION }
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    private final Clock clock;

    public VaultReferences(JdbcTemplate db,TransactionTemplate tx,Clock clock){
        this.clock=clock;
        this.db=db;
        this.tx=tx;
    }

    public void bind(VaultPort.Command command,UUID domain,Kind kind,UUID entity){
        Objects.requireNonNull(command);
        String d=domain.toString(),e=entity.toString(),k=kind.name();
        tx.executeWithoutResult(status->{
            // Serialize with inbox admission so no event falls between lookup and binding.
            db.queryForObject("select id from bridge_gate where id=1 for update",Integer.class);
            db.queryForObject("select firm from tenant where firm=? for update",String.class,command.firm());
            var operations=db.query("""
                select o.kind from operation o join vault_domain v on v.firm=o.firm and v.wallet_mode=o.wallet_mode
                where v.domain_id=? and o.firm=? and o.id=? and o.digest=? and o.network=?
                  and o.payload=? and ((o.kind<>'asset' and o.state in ('UNKNOWN','ACTIVE','SETTLED'))
                    or (o.kind='asset' and o.state in ('UNKNOWN','ACCEPTED') and ?='INTENT' and exists(
                        select 1 from asset_change ac where ac.operation_id=o.id and ac.domain_id=v.domain_id)))
                """,(rs,i)->rs.getString(1),d,command.firm(),command.id(),command.digest(),
                command.network(),command.payload(),k);
            if(operations.size()!=1 || (kind==Kind.ACCOUNT && !"wallet".equals(operations.getFirst()))
                    || ((kind==Kind.TRANSFER || kind==Kind.TRANSACTION)
                    && !"transfer".equals(operations.getFirst())))
                throw new IllegalArgumentException("Unverified Vault operation binding");
            var existing=db.queryForList("""
                select operation_id from vault_reference where domain_id=? and entity_kind=? and entity_id=?
                """,String.class,d,k,e);
            if(existing.contains(command.id()))return;
            // One ledger transaction may batch several transfers.
            if(!existing.isEmpty() && kind!=Kind.TRANSACTION)
                throw new IllegalStateException("Conflicting Vault operation reference");
            db.update("""
                insert into vault_reference(domain_id,entity_kind,entity_id,firm,operation_id)
                values(?,?,?,?,?)
                """,d,k,e,command.firm(),command.id());
            String primary=switch(kind){
                case ACCOUNT -> "REFRESH_ACCOUNT";
                case INTENT -> "RECONCILE_INTENT";
                case TRANSFER -> "RECONCILE_TRANSFER";
                case TRANSACTION -> "RECONCILE_TRANSACTION";
            };
            String secondary=switch(kind){
                case ACCOUNT -> "REFRESH_BALANCE";
                case TRANSFER -> "REVIEW_QUARANTINE";
                default -> primary;
            };
            var prior=db.queryForList("""
                select event_id from bridge_projection where domain_id=? and entity_key=?
                    and action_code in (?,?) order by last_seq desc limit 1
                """,String.class,d,e,primary,secondary);
            long now=clock.instant().getEpochSecond();
            if(!prior.isEmpty() && db.update("""
                update operation set retry_at=? where firm=? and id=? and state='UNKNOWN' and retry_at>?
                """,now,command.firm(),command.id(),now)==1){
                db.update("""
                    insert into audit_event(firm,actor,action_code,ref,reason,ts)
                    values(?,'vault-events','STATUS_REQUESTED',?,?,?)
                    """,command.firm(),command.id(),prior.getFirst(),now);
            }
        });
    }
}
