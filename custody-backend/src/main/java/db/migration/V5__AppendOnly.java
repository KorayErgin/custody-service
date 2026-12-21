package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** The runtime role must not own the tables or have DDL/trigger privileges. */
public final class V5__AppendOnly extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return;
        try(var statement=connection.createStatement()){
            statement.execute("""
                CREATE FUNCTION custody_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  RAISE EXCEPTION 'audit records are append only' USING ERRCODE='42501';
                END;
                $$
                """);
            for(String table:new String[]{"audit_event","audit_receipt"}){
                statement.execute("CREATE TRIGGER prevent_change BEFORE UPDATE OR DELETE OR TRUNCATE ON "+
                    table+" FOR EACH STATEMENT EXECUTE FUNCTION custody_append_only()");
            }
        }
    }
}
