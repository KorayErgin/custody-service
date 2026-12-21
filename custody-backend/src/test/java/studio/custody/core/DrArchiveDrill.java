package studio.custody.core;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.bridge.enabled=false","custody.alerts.poll-ms=600000"})
class DrArchiveDrill {
    @Autowired Ledger ledger;
    @Autowired Environment env;

    @Test void archive(){
        var path=Path.of(env.getRequiredProperty("DRILL_ARCHIVE"));
        var exporter=new AuditArchive(ledger.db,ledger.tx,ledger.clock,env,path.toString());
        for(int i=0;i<10;i++){
            exporter.export();
            int pending=ledger.db.queryForObject("""
                select count(*) from audit_event e left join audit_receipt r using(seq)
                where r.seq is null
                """,Integer.class);
            if(pending==0)return;
        }
        fail("Incomplete archive");
    }
}
