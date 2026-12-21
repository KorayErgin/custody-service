package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public final class V16__RetentionSignatures extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var c=context.getConnection();
        try(var s=c.createStatement()){
            s.execute("""
                CREATE TABLE retention_signature (
                  seq BIGINT REFERENCES retention_proof(seq), key_id CHAR(64) NOT NULL,
                  signature VARCHAR(86) NOT NULL, PRIMARY KEY(seq,key_id)
                )
                """);
            if("PostgreSQL".equals(c.getMetaData().getDatabaseProductName()))
                s.execute("""
                    CREATE TRIGGER prevent_change BEFORE UPDATE OR DELETE OR TRUNCATE ON retention_signature
                    FOR EACH STATEMENT EXECUTE FUNCTION custody_append_only()
                    """);
        }
    }
}
