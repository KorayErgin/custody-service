package studio.custody.events;

import org.springframework.jdbc.core.JdbcTemplate;

/** Synchronous local actions in the inbox transaction. No external I/O or financial decision. */
final class EventActions {
    private EventActions(){}

    static void apply(JdbcTemplate db,VaultEvent event,long now){
        String action=event.action();
        if(action.startsWith("REVIEW_") || action.equals("AUDIT_CONFIGURATION")){
            db.update("""
                insert into audit_event(firm,actor,action_code,ref,reason,ts)
                select firm,'vault-events',?,?,?,? from vault_domain where domain_id=?
                """,action,event.id(),event.type(),now,event.domain());
        }
        String kind=switch(action){
            case "RECONCILE_INTENT" -> "INTENT";
            case "RECONCILE_TRANSFER","REVIEW_QUARANTINE" -> "TRANSFER";
            case "RECONCILE_TRANSACTION" -> "TRANSACTION";
            case "REFRESH_ACCOUNT","REFRESH_BALANCE" -> "ACCOUNT";
            default -> null;
        };
        if(kind==null || event.reference()==null)return;
        var matches=db.query("""
            select r.firm,r.operation_id from vault_reference r
            join vault_domain d on d.domain_id=r.domain_id and d.firm=r.firm
            join operation o on o.id=r.operation_id and o.firm=r.firm and o.wallet_mode=d.wallet_mode
            where r.domain_id=? and r.entity_kind=? and r.entity_id=?
            order by r.operation_id
            """,(rs,i)->new Match(rs.getString(1),rs.getString(2)),
            event.domain(),kind,event.reference());
        for(var match:matches){
            // Only expedite read-only reconciliation. A live balance read always queries Vault.
            int changed=db.update("""
                update operation set retry_at=? where firm=? and id=? and state='UNKNOWN' and retry_at>?
                """,now,match.firm(),match.operation(),now);
            if(changed==1 || action.startsWith("REFRESH_")){
                db.update("""
                    insert into audit_event(firm,actor,action_code,ref,reason,ts)
                    values(?,'vault-events',?,?,?,?)
                    """,match.firm(),changed==1?"STATUS_REQUESTED":action,match.operation(),event.id(),now);
            }
        }
    }

    private record Match(String firm,String operation){}
}
