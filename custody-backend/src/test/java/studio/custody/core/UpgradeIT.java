package studio.custody.core;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.LocalDate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class UpgradeIT {
    @ParameterizedTest @ValueSource(booleans={true,false})
    void upgradeChecksPreviousSealedDays(boolean valid){
        String schema="upgrade_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:35432/postgres?currentSchema="+schema,
            "postgres",System.getenv("TEST_PASSWORD"));
        Flyway.configure().schemas(schema).dataSource(ds).target("12").load().migrate();
        var db=new JdbcTemplate(ds);
        db.update("insert into tenant(firm) values('fixture')");
        db.update("""
            insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created)
            values('a','fixture','wallet','bitcoin','a','maker','person','ACTIVE',0,0,?,'{}',1)
            """,Ledger.hash("wallet"));
        var day=LocalDate.of(2025,1,1);
        db.update("insert into book_scope values('a',?,100,1)",day);
        for(int i=0;i<2;i++){
            String b=Ledger.hash("book"+i),p=Ledger.hash("provider"+i);
            db.update("insert into book_close values('a',?,100,0,1,?)",day.plusDays(i),b);
            db.update("insert into provider_close values('a',?,?,1,?)",day.plusDays(i),valid || i==0?100:99,p);
            db.update("insert into book_result values('a',?,'MATCH',100,100,1,1800000000,?)",
                day.plusDays(i),Ledger.hash(b+p));
        }
        var upgrade=Flyway.configure().schemas(schema).dataSource(ds).load();
        if(valid)assertTrue(upgrade.migrate().success);
        else {
            assertThrows(FlywayException.class,upgrade::migrate);
            assertEquals("14",upgrade.info().current().getVersion().getVersion());
        }
        assertEquals(2,db.queryForObject("select count(*) from book_result where reason='MATCH'",Integer.class));
    }
}
