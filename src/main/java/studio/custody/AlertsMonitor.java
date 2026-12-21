package studio.custody;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Alerts are durable before the local SIEM logger is called. No network destination. */
@Component
final class AlertsMonitor {
    private static final Logger SIEM=LoggerFactory.getLogger("custody.siem");
    private final Ledger ledger;
    private final long unknownSeconds,lagSeconds;
    private final boolean archiveEnabled;

    AlertsMonitor(Ledger ledger,@Value("${custody.alerts.unknown-seconds:300}") long unknownSeconds,
                  @Value("${custody.alerts.lag-seconds:120}") long lagSeconds,
                  @Value("${custody.audit.directory:}") String archiveDirectory){
        this.ledger=ledger;
        this.unknownSeconds=unknownSeconds;
        this.lagSeconds=lagSeconds;
        if(unknownSeconds<1 || lagSeconds<1 || unknownSeconds>86400 || lagSeconds>86400)
            throw new IllegalArgumentException("Alert deadlines must be 1..86400 seconds");
        archiveEnabled=!archiveDirectory.isBlank();
    }

    private void lock(){
        ledger.db.queryForObject("select id from ops_alert_gate where id=1 for update",Integer.class);
    }
    @Scheduled(fixedDelayString="${custody.alerts.poll-ms:15000}")
    public void scan(){
        ledger.tx.executeWithoutResult(tx->{
            lock();
            long now=ledger.now();
            collect("""
                select 'unknown/'||id,firm,'UNKNOWN_TIMEOUT',id from operation
                where state='UNKNOWN' and coalesce(dispatched,created)<=?
                  and not exists(select 1 from ops_alert a where a.source_key='unknown/'||operation.id)
                order by created,id limit 100
                """,now,now-unknownSeconds);
            collect("""
                select 'audit/'||seq,firm,action_code,ref from audit_event e
                where action_code in ('FROZEN','UNFROZEN','ANOMALY','RECONCILE_REQUESTED',
                                      'REVIEW_TRUST','REVIEW_POLICY','REVIEW_QUARANTINE','REVIEW_COMPLIANCE','REVIEW_LEDGER')
                  and not exists(select 1 from ops_alert a where a.source_key='audit/'||e.seq)
                order by seq limit 100
                """,now);
            collect("""
                select 'audit/'||seq,firm,action_code,ref from audit_event e
                where action_code in ('BLOCKED','HELD')
                  and not exists(select 1 from ops_alert a where a.source_key='audit/'||e.seq)
                order by seq limit 100
                """,now);
            if(archiveEnabled)collect("""
                select 'archive/'||e.seq,null,'ARCHIVE_DELAY',null from audit_event e
                where e.ts<=? and not exists(select 1 from audit_receipt r where r.seq=e.seq)
                  and not exists(select 1 from ops_alert a where a.source_key='archive/'||e.seq)
                order by e.seq limit 100
                """,now,now-lagSeconds);
            collect("""
                select 'outbox/'||o.domain_id||'/'||o.event_id,null,'OUTBOX_DELAY',null
                from bridge_outbox o join bridge_inbox i on i.domain_id=o.domain_id and i.event_id=o.event_id
                where o.sent_ms is null and i.received_ms<=? and not exists(
                    select 1 from ops_alert a where a.source_key='outbox/'||o.domain_id||'/'||o.event_id)
                order by i.received_ms limit 100
                """,now,(now-lagSeconds)*1000);
            collect("""
                select 'quarantine/'||id,null,'QUARANTINE',null from bridge_quarantine q
                where not exists(select 1 from ops_alert a where a.source_key='quarantine/'||q.id)
                order by id limit 100
                """,now);
        });
        ledger.tx.executeWithoutResult(tx->{
            lock();
            var pending=ledger.db.query("""
                select id,code,created from ops_alert where logged_at is null
                order by case when code in ('FROZEN','UNFROZEN','UNKNOWN_TIMEOUT','ANOMALY') then 0 else 1 end,
                created,id limit 600
                """,(rs,i)->new LogEntry(rs.getString(1),rs.getString(2),rs.getLong(3)));
            for(var row:pending){
                SIEM.warn("custody_alert id={} code={} created={}",row.id(),row.code(),row.created());
                ledger.db.update("update ops_alert set logged_at=? where id=?",ledger.now(),row.id());
            }
        });
    }
    private record LogEntry(String id,String code,long created){}
    private record Signal(String key,String firm,String code,String ref){}
    private void collect(String query,long now,Object... args){
        var signals=ledger.db.query(query,(rs,i)->new Signal(rs.getString(1),rs.getString(2),
            rs.getString(3),rs.getString(4)),args);
        for(var signal:signals){
            ledger.db.update("insert into ops_alert(id,source_key,firm,code,ref,created) values(?,?,?,?,?,?)",
                UUID.randomUUID().toString().replace("-",""),signal.key(),signal.firm(),signal.code(),signal.ref(),now);
        }
    }
}
