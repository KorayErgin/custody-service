package studio.custody.core;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;

final class SiemDelivery {
    record Alert(String id, String code, long created) {}
    interface Transport {
        boolean send(Alert alert) throws IOException, InterruptedException;
    }
    private record Claim(Alert alert, String lease, int attempt) {}
    private final Ledger l;
    private final Transport transport;

    SiemDelivery(Ledger ledger,Transport transport) {
        this.l=ledger;
        this.transport=transport;
    }

    private Thread worker;
    private boolean stopped;

    @Scheduled(fixedDelayString="${custody.siem.poll-ms:1000}")
    public synchronized void dispatch(){
        if(stopped || (worker!=null && worker.isAlive()))return;
        worker=Thread.ofVirtual().name("siem-delivery").start(()->{
            try {poll();}
            catch(RuntimeException failure){
                System.getLogger("siem-delivery").log(System.Logger.Level.ERROR,"SIEM_POLL_FAILED");
            }
        });
    }

    @jakarta.annotation.PreDestroy
    synchronized void stop(){
        stopped=true;
        if(worker!=null)worker.interrupt();
    }

    public void poll(){
        for(int i=0;i<25 && !Thread.currentThread().isInterrupted();i++) {
            if(!deliverOne()) break;
        }
    }

    // Only selection and reservation share the short DB lock. HTTP runs after commit.
    private Claim claim(){
        return l.tx.execute(tx->{
            l.db.queryForObject("select id from ops_alert_gate where id=1 for update",Integer.class);
            long now=l.now();
            var rows=l.db.query("""
                select a.id,a.code,a.created,d.attempts from ops_alert a
                left join siem_delivery d on d.alert_id=a.id
                where d.alert_id is null or (d.delivered_at is null and d.retry_at<=?)
                order by case when a.code in ('RETENTION_DELAY','BOOK_BREAK','FROZEN','UNFROZEN','UNKNOWN_TIMEOUT','ANOMALY') then 0 else 1 end,
                         coalesce(d.retry_at,a.created),a.id limit 1
                """,(rs,i)->new Claim(new Alert(rs.getString(1),rs.getString(2),rs.getLong(3)),
                        UUID.randomUUID().toString(),rs.getInt(4)+1),now);
            if(rows.isEmpty())return null;
            var c=rows.getFirst();
            if(c.attempt()==1) {
                l.db.update("insert into siem_delivery(alert_id,attempts,retry_at,lease) values(?,1,?,?)",
                    c.alert().id(),now+30,c.lease());
            } else if(l.db.update("""
                update siem_delivery set attempts=?,retry_at=?,lease=?
                where alert_id=? and attempts=? and delivered_at is null and retry_at<=?
                """,c.attempt(),now+30,c.lease(),c.alert().id(),c.attempt()-1,now)!=1) return null;
            return c;
        });
    }

    boolean deliverOne(){
        Claim c=claim();
        if(c==null)return false;
        String error=null;
        try {
            if(!transport.send(c.alert()))error="NO_ACK";
        } catch(InterruptedException e){
            Thread.currentThread().interrupt();
            error="INTERRUPTED";
        } catch(HttpTimeoutException e){
            error="TIMEOUT";
        } catch(IOException | RuntimeException e){
            error="TRANSPORT";
        }
        // A timed out worker cannot overwrite the result of a newer owner.
        if(error==null){
            l.db.update("""
                update siem_delivery set delivered_at=?,lease=null,last_error=null
                where alert_id=? and lease=? and delivered_at is null
                """,l.now(),c.alert().id(),c.lease());
        }else{
            long delay=Math.min(900L,5L << Math.min(c.attempt()-1,8));
            l.db.update("""
                update siem_delivery set retry_at=?,last_error=?,lease=null
                where alert_id=? and lease=? and delivered_at is null
                """,l.now()+delay,error,c.alert().id(),c.lease());
        }
        return true;
    }
}
