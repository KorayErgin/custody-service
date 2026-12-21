package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Preserve the V15 evidence digest, freeze the two new evidence rows with the same day lock. */
public final class V22__SealIndependentCuts extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName()))return;
        try(var s=connection.createStatement()){
            s.execute("CREATE TRIGGER seal_day BEFORE INSERT OR UPDATE OR DELETE ON custody_close FOR EACH ROW EXECUTE FUNCTION custody_check_day()");
            s.execute("""
                CREATE FUNCTION custody_verify_external() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.reason='MATCH' AND (EXISTS(SELECT 1 FROM custody_close WHERE wallet=NEW.wallet AND business_day=NEW.business_day)
                      OR EXISTS(SELECT 1 FROM custody_close_required WHERE wallet=NEW.wallet AND start_day<=NEW.business_day))
                  AND (SELECT count(*) FROM custody_close x JOIN book_close b USING(wallet,business_day)
                    JOIN provider_close p USING(wallet,business_day)
                    WHERE x.wallet=NEW.wallet AND x.business_day=NEW.business_day AND x.units=NEW.actual
                      AND x.cut_version=NEW.provider_version AND x.evidence_digest ~ '^[0-9a-f]{64}$'
                      AND x.evidence_digest NOT IN (b.evidence_digest,p.evidence_digest))<>2
                  THEN RAISE EXCEPTION 'independent evidence missing'; END IF;
                  RETURN NEW;
                END; $$
                """);
            s.execute("CREATE TRIGGER verify_external BEFORE INSERT OR UPDATE ON book_result FOR EACH ROW EXECUTE FUNCTION custody_verify_external()");
            s.execute("CREATE TRIGGER prevent_change BEFORE UPDATE OR DELETE OR TRUNCATE ON custody_close_required FOR EACH STATEMENT EXECUTE FUNCTION custody_append_only()");
        }
    }
}
