package studio.custody.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Clock;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import static java.nio.file.StandardOpenOption.*;

/** A separately managed retention mount must enforce immutability outside the JVM. */
@Component
final class AuditArchive {
    record Entry(long seq,String firm,String actor,String action,String ref,String reason,long ts){}
    private final Path dir;
    final long retentionSeconds;
    final RetentionVerifier retention;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ObjectMapper codec=new ObjectMapper();

    AuditArchive(JdbcTemplate db,TransactionTemplate tx,Clock clock,Environment env,
                 @Value("${custody.audit.directory:}") String directory){
        this.db=db;this.tx=tx;this.clock=clock;
        long days=env.getProperty("custody.audit.retention-days",Long.class,0L);
        if(days<0 || days>36500 || (env.matchesProfiles("prod") && days==0))
            throw new IllegalStateException("Approved audit retention required");
        retentionSeconds=days*86400;
        retention=days>0?new RetentionVerifier(env):null;
        dir=directory.isBlank()?null:Path.of(directory);
        if(dir==null && (retentionSeconds>0 || env.matchesProfiles("prod"))) throw new IllegalStateException("Missing audit directory");
        if(dir!=null && (!dir.isAbsolute() || !Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)
                || !Files.isWritable(dir))) throw new IllegalStateException("Invalid audit directory");
    }
    @Scheduled(fixedDelayString="${custody.audit.interval-ms:1000}")
    public void export(){
        if(dir==null) return;
        for(int i=0;i<100;i++){
            Boolean moved=tx.execute(s->{
                db.queryForObject("select id from audit_gate where id=1 for update",Integer.class);
                var rows=db.query("""
                    select e.* from audit_event e left join audit_receipt r on r.seq=e.seq
                    where r.seq is null order by e.seq limit 1
                    """,(rs,n)->new Entry(rs.getLong("seq"),rs.getString("firm"),rs.getString("actor"),
                        rs.getString("action_code"),rs.getString("ref"),rs.getString("reason"),rs.getLong("ts")));
                if(rows.isEmpty())return false;
                var row=rows.getFirst();
                try{
                    String json=codec.writeValueAsString(row);
                    byte[] bytes=json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    Path target=dir.resolve(row.seq()+".json");
                    try(var file=FileChannel.open(target,CREATE_NEW,WRITE,LinkOption.NOFOLLOW_LINKS)){
                        var data=ByteBuffer.wrap(bytes);
                        while(data.hasRemaining())file.write(data);
                        file.force(true);
                    }catch(FileAlreadyExistsException prior){
                        // A crash after writing but before the database commit can leave this file.
                    }
                    try(var in=Files.newInputStream(target,READ,LinkOption.NOFOLLOW_LINKS)){
                        if(!Arrays.equals(bytes,in.readNBytes(bytes.length+1)))
                            throw new IllegalStateException("Audit archive conflict at "+row.seq());
                    }
                    try(var folder=FileChannel.open(dir,READ)){folder.force(true);}
                    db.update("insert into audit_receipt(seq,digest,archived) values(?,?,?)",
                        row.seq(),Ledger.hash(json),clock.instant().getEpochSecond());
                    return true;
                }catch(IOException failure){throw new UncheckedIOException(failure);}
            });
            if(!Boolean.TRUE.equals(moved))return;
        }
    }
    private record Archived(Entry entry,String digest){}
    private boolean remote(Ledger.Op op){
        try{return "RIPPLE_POLICY".equals(codec.readTree(op.payload()).path("approvalSource").asText());}
        catch(IOException invalid){throw CustodyError.exception(409,"INTEGRITY");}
    }
    void requireArchived(Ledger.Op op){
        if(dir==null)return;
        var records=db.query("""
            select e.*,r.digest from audit_event e join audit_receipt r on r.seq=e.seq
            where e.firm=? and e.ref=? and e.action_code in ('CREATED','approve')
            """,(rs,n)->new Archived(new Entry(rs.getLong("seq"),rs.getString("firm"),rs.getString("actor"),
                rs.getString("action_code"),rs.getString("ref"),rs.getString("reason"),rs.getLong("ts")),
                rs.getString("digest")),op.firm(),op.id());
        var expected=new java.util.HashSet<>(db.queryForList(
            "select actor from approval where op_id=? and digest=?",String.class,op.id(),op.digest()));
        Ledger.require(Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)
            && expected.size()==(op.kind().equals("wallet") || remote(op)?0:2)
            && records.size()==1+expected.size(),503,"AUDIT_NOT_ARCHIVED");
        boolean created=false;
        for(var record:records){
            Entry e=record.entry();
            Ledger.require(op.digest().equals(e.reason()),503,"AUDIT_MISMATCH");
            if("CREATED".equals(e.action())){
                Ledger.require(!created && e.actor().equals(op.maker()),503,"AUDIT_MISMATCH");
                created=true;
            }else Ledger.require(expected.remove(e.actor()),503,"AUDIT_MISMATCH");
            if(retentionSeconds>0){
                long now=clock.instant().getEpochSecond();
                Ledger.require(retention.confirmed(db,e.seq(),record.digest(),now,Math.addExact(e.ts(),retentionSeconds)),
                    503,"RETENTION_UNVERIFIED");
            }
            Path file=dir.resolve(e.seq()+".json");
            Ledger.require(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS),503,"AUDIT_MISSING");
            try(var input=Files.newInputStream(file,READ,LinkOption.NOFOLLOW_LINKS)){
                String json=codec.writeValueAsString(e);
                byte[] bytes=json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                Ledger.require(Ledger.hash(json).equals(record.digest())
                    && Arrays.equals(bytes,input.readNBytes(bytes.length+1)),503,"AUDIT_MISMATCH");
            }catch(IOException unavailable){throw new UncheckedIOException(unavailable);}
        }
        Ledger.require(created && expected.isEmpty(),503,"AUDIT_MISMATCH");
    }
}
