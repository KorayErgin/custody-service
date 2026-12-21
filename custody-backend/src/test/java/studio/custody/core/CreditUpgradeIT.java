package studio.custody.core;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class CreditUpgradeIT {
    @Test void rejectMalformedCreditAndAllowVerifiedReplacement(){
        String schema="credit_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:35432/postgres?currentSchema="+schema,
            "postgres",System.getenv("TEST_PASSWORD"));
        Flyway.configure().schemas(schema).dataSource(ds).target("25").load().migrate();
        var db=new JdbcTemplate(ds);
        db.update("insert into tenant(firm) values('fixture')");
        for(String id:new String[]{"source","target","old","sealed","valid"}){
            boolean wallet=id.equals("source")||id.equals("target");
            db.update("""
                insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created)
                values(?,'fixture',?,'bitcoin',?,'maker','person',?,10,0,?,'{}',1)
                """,id,wallet?"wallet":"transfer",wallet?id:"source",wallet?"ACTIVE":"SETTLED",Ledger.hash(id));
            if(!wallet)db.update("insert into rebalance_order values('fixture',?,'target')",id);
        }
        String insert="insert into rebalance_credit values(?,'target',date '2025-01-02',10,?,?)";
        db.update(insert,"old",Ledger.hash("old"),"bad");
        db.update(insert,"valid",Ledger.hash("valid"),Ledger.hash("valid-proof"));
        db.update("insert into rebalance_credit values('sealed','target',date '2025-01-01',10,?,'sealed-bad')",Ledger.hash("sealed"));
        db.update("insert into book_scope values('target',date '2025-01-01',100,1)");
        String book=Ledger.hash("book"),provider=Ledger.hash("provider");
        for(int day:new int[]{1,2}){
            var date=java.time.LocalDate.of(2025,1,day);
            db.update("insert into book_close values('target',?,100,0,1,?)",date,book);
            db.update("insert into provider_close values('target',?,100,1,?)",date,provider);
        }
        db.update("insert into book_result values('target',date '2025-01-01','MATCH',100,100,1,1800000000,?)",Ledger.hash(book+provider));
        assertEquals(3,db.queryForObject("select count(*) from rebalance_credit",Integer.class));
        assertTrue(Flyway.configure().schemas(schema).dataSource(ds).target("26").load().migrate().success);
        assertEquals(2,db.queryForObject("select count(*) from rebalance_credit",Integer.class));
        assertEquals("bad",db.queryForObject("select evidence_digest from rebalance_credit_quarantine where operation_id='old'",String.class));
        assertEquals("sealed-bad",db.queryForObject("select evidence_digest from rebalance_credit where operation_id='sealed'",String.class));
        assertEquals(Ledger.hash("valid-proof"),db.queryForObject("select evidence_digest from rebalance_credit where operation_id='valid'",String.class));
        assertThrows(DataAccessException.class,()->db.update("delete from rebalance_credit_quarantine"));
        for(String invalid:new String[]{"bad","A".repeat(64),Ledger.hash("old"),book,provider}){
            assertThrows(DataIntegrityViolationException.class,()->db.update(insert,"old",Ledger.hash("old"),invalid));
        }
        assertEquals(1,db.update(insert,"old",Ledger.hash("old"),Ledger.hash("verified-proof")));
        assertThrows(DataAccessException.class,()->db.update("delete from rebalance_credit where operation_id='old'"));
        assertEquals(3,db.queryForObject("select count(*) from rebalance_credit",Integer.class));
    }
}
