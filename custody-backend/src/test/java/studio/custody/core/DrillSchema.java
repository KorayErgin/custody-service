package studio.custody.core;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DrillSchema {
    @Test void migrateDisposableDatabase(){
        assertEquals("isolated",System.getenv("CUSTODY_SCHEMA_DRILL"));
        var flyway=Flyway.configure().dataSource("jdbc:postgresql://127.0.0.1:35432/drill_schema",
            "postgres",System.getenv("TEST_PASSWORD")).load();
        flyway.migrate();
        flyway.validate();
        assertEquals(0,flyway.info().pending().length);
    }
}
