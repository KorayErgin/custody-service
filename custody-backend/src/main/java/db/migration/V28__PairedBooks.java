package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public final class V28__PairedBooks extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName()))return;
        try(var s=connection.createStatement()){
            s.execute("""
                CREATE FUNCTION custody_require_pair() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF EXISTS (
                    SELECT 1 FROM rebalance_credit x JOIN operation o ON o.id=x.operation_id
                    WHERE x.business_day=NEW.business_day AND NEW.wallet IN(o.wallet,x.target_wallet)
                    AND NOT EXISTS (
                      SELECT 1 FROM book_result b WHERE b.business_day=x.business_day AND b.reason='MATCH'
                      AND b.wallet=CASE WHEN NEW.wallet=o.wallet THEN x.target_wallet ELSE o.wallet END
                    )
                  ) THEN RAISE EXCEPTION 'incomplete paired close' USING ERRCODE='23514'; END IF;
                  RETURN NULL;
                END; $$
                """);
            s.execute("""
                CREATE CONSTRAINT TRIGGER verify_pair AFTER INSERT OR UPDATE ON book_result
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.reason='MATCH')
                EXECUTE FUNCTION custody_require_pair()
                """);
        }
    }
}
