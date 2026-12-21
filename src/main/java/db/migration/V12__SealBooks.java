package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public final class V12__SealBooks extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName()))return;
        try(var s=connection.createStatement()){
            s.execute("""
                CREATE FUNCTION custody_check_day() RETURNS trigger LANGUAGE plpgsql AS $$
                DECLARE w varchar; d date;
                BEGIN
                  IF TG_OP='UPDATE' AND (NEW.wallet,NEW.business_day) IS DISTINCT FROM (OLD.wallet,OLD.business_day)
                  THEN RAISE EXCEPTION 'immutable day'; END IF;
                  IF TG_OP='DELETE' THEN w:=OLD.wallet; d:=OLD.business_day;
                  ELSE w:=NEW.wallet; d:=NEW.business_day; END IF;
                  PERFORM 1 FROM tenant WHERE firm=(SELECT firm FROM operation WHERE id=w) FOR UPDATE;
                  IF EXISTS(SELECT 1 FROM book_result WHERE wallet=w AND business_day=d AND reason='MATCH')
                  THEN RAISE EXCEPTION 'sealed day'; END IF;
                  IF TG_OP='DELETE' THEN RETURN OLD; END IF;
                  RETURN NEW;
                END; $$
                """);
            for(String table:new String[]{"book_close","provider_close","book_debit","book_result"})
                s.execute("CREATE TRIGGER seal_day BEFORE INSERT OR UPDATE OR DELETE ON "+table+
                    " FOR EACH ROW EXECUTE FUNCTION custody_check_day()");
            for(String table:new String[]{"book_scope","settlement_record"})
                s.execute("CREATE TRIGGER prevent_change BEFORE UPDATE OR DELETE OR TRUNCATE ON "+table+
                    " FOR EACH STATEMENT EXECUTE FUNCTION custody_append_only()");
        }
    }
}
