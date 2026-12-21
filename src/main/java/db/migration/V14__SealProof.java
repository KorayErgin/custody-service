package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public final class V14__SealProof extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName()))return;
        try(var s=connection.createStatement()){
            s.execute("""
                CREATE TRIGGER prevent_change BEFORE UPDATE OR DELETE OR TRUNCATE ON retention_proof
                FOR EACH STATEMENT EXECUTE FUNCTION custody_append_only()
                """);
        }
    }
}
