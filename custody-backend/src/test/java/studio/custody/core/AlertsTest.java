package studio.custody.core;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:alerts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "custody.alerts.poll-ms=3600000"})
@ActiveProfiles("test")
class AlertsTest {
    @Autowired Ledger ledger;
    @Autowired AlertService api;

    @Test void operationsAreDurableAndIsolated(){
        var db=ledger.db;
        var risk=new Actor("alerts-a","officer","risk","p");
        var other=new Actor("alerts-b","officer","risk","p");
        db.update("insert into tenant(firm,frozen) values(?,true),(?,false)",risk.firm(),other.firm());
        long now=ledger.now();
        db.update("""
            insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,dispatched)
            values('test-op',?,'transfer','bitcoin','wallet','maker','maker','UNKNOWN',1,1,?,'{}',?,?)
            """,risk.firm(),"0".repeat(64),now-601,now-600);
        db.update("insert into audit_event(firm,actor,action_code,ts) values(?,?,?,?)",risk.firm(),"risk","FROZEN",now-300);
        db.update("insert into bridge_quarantine(reason,raw_body,received_ms) values('bad',?,?)",new byte[]{1},now*1000);
        db.update("insert into bridge_inbox values('domain','event',1,'type',?,?)",new byte[]{1},(now-300)*1000);
        db.update("insert into bridge_outbox(domain_id,event_id,seq,topic,attempts,due_ms,sent_ms) values('domain','event',1,'test',0,0,null)");
        var monitor=new AlertsMonitor(ledger,300,120,"enabled");
        monitor.scan();
        monitor.scan();
        assertEquals(5,db.queryForObject("select count(*) from ops_alert where logged_at is not null",Integer.class));
        assertEquals(3,db.queryForObject("select count(*) from ops_alert where firm is null",Integer.class));
        assertTrue(api.open(other).isEmpty());
        assertEquals(2,api.open(risk).size());
        var alert=api.open(risk).stream().filter(a->"UNKNOWN_TIMEOUT".equals(a.code())).findFirst().orElseThrow();
        var body=ledger.json.createObjectNode();
        var key="alert-ack-key-001";
        assertEquals(404,assertThrows(ResponseStatusException.class,
            ()->api.acknowledge(other,alert.id(),key,body)).getStatusCode().value());
        assertEquals(403,assertThrows(ResponseStatusException.class,
            ()->api.open(new Actor(risk.firm(),"reader","reader","reader"))).getStatusCode().value());
        var ack=api.acknowledge(risk,alert.id(),key,body);
        assertTrue(ack.path("acknowledged").asBoolean());
        assertEquals(ack,api.acknowledge(risk,alert.id(),key,body));
        assertEquals(1,db.queryForObject("select count(*) from audit_event where action_code='ALERT_ACK'",Integer.class));
        assertEquals("UNKNOWN",db.queryForObject("select state from operation where id='test-op'",String.class));
        for(int i=0;i<110;i++)
            ledger.audit(risk,"HELD",null,"UNCONFIRMED");
        ledger.audit(risk,"FROZEN","urgent",null);
        monitor.scan();
        assertTrue(api.open(risk).stream().anyMatch(a->"urgent".equals(a.ref())));
        assertTrue(db.queryForObject("select frozen from tenant where firm=?",Boolean.class,risk.firm()));
    }
}
