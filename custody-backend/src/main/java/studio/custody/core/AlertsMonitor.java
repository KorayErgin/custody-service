package studio.custody.core;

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
    private long cursor,upper;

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
                where action_code in ('RETENTION_DELAY','BOOK_BREAK','FROZEN','UNFROZEN','ANOMALY','RECONCILE_REQUESTED',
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
                order by case when code in ('RETENTION_DELAY','BOOK_BREAK','FROZEN','UNFROZEN','UNKNOWN_TIMEOUT','ANOMALY') then 0 else 1 end,
                created,id limit 600
                """,(rs,i)->new LogEntry(rs.getString(1),rs.getString(2),rs.getLong(3)));
            for(var row:pending){
                SIEM.warn("custody_alert id={} code={} created={}",row.id(),row.code(),row.created());
                ledger.db.update("update ops_alert set logged_at=? where id=?",ledger.now(),row.id());
            }
        });
    }
    @Scheduled(fixedDelayString="${custody.audit.review-ms:1000}")
    public void review(){review(ledger.archive,ledger.now());}

    // Freeze a high-water mark so a constant stream cannot prevent revisiting older signatures.
    synchronized void review(AuditArchive archive,long now){
        if(archive.retention==null)return;
        long period=archive.retentionSeconds;
        if(upper==0)upper=ledger.db.queryForObject("select coalesce(max(seq),0) from audit_receipt",Long.class);
        var results=new java.util.LinkedHashMap<Long,Boolean>();
        ledger.db.query("""
            select batch.seq,batch.digest,s.key_id,s.signature,p.object_id,p.verified_at,p.retained_until
            from (
              select r.seq,r.digest,r.archived,e.ts from audit_receipt r join audit_event e on e.seq=r.seq
              where r.seq>? and r.seq<=? and r.archived<=? and e.ts+?>?
                and not exists(select 1 from ops_alert a where a.source_key='proof/'||r.seq)
              order by r.seq limit 256
            ) batch
            left join retention_proof p on p.seq=batch.seq and p.digest=batch.digest
              and p.verified_at between batch.archived and ? and p.retained_until>=batch.ts+? and p.retained_until>?
            left join retention_signature s on s.seq=p.seq
            order by batch.seq
            """,r->{
                long seq=r.getLong(1);
                boolean valid=r.getString(3)!=null && archive.retention.accepts(r.getString(3),r.getString(4),
                    seq,r.getString(2),r.getString(5),r.getLong(6),r.getLong(7));
                results.merge(seq,valid,Boolean::logicalOr);
            },cursor,upper,now-lagSeconds,period,now,now,period,now);
        if(results.containsValue(false))ledger.tx.executeWithoutResult(tx->{
            lock();
            results.forEach((seq,valid)->{
                if(!valid)ledger.db.update("""
                    insert into ops_alert(id,source_key,code,created)
                    select ?,?,'RETENTION_DELAY',? where not exists(select 1 from ops_alert where source_key=?)
                    """,UUID.randomUUID().toString().replace("-",""),"proof/"+seq,now,"proof/"+seq);
            });
        });
        if(results.size()<256){cursor=0;upper=0;}
        else cursor=results.lastEntry().getKey();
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
