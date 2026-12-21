package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Keep legacy seals intact. New four-source closes include the two independent feeds. */
public final class V25__BindExternalEvidence extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName()))return;
        try(var s=connection.createStatement()){
            String definition;
            try(var rs=s.executeQuery("select pg_get_functiondef('custody_verify_close()'::regprocedure)")){
                rs.next();
                definition=rs.getString(1);
            }
            String old="b.evidence_digest||p.evidence_digest";
            if(definition.indexOf(old)<0 || definition.indexOf(old)!=definition.lastIndexOf(old))
                throw new IllegalStateException("Unexpected close verifier");
            s.execute(definition.replace(old,"""
                CASE WHEN EXISTS (SELECT 1 FROM custody_close x WHERE x.wallet=b.wallet AND x.business_day=b.business_day)
                THEN (SELECT 'v2|'||b.wallet||'|'||to_char(b.business_day,'YYYY-MM-DD')||'|'||b.provider_version||
                      '|BOOK='||b.evidence_digest||'|PROVIDER='||p.evidence_digest||
                      '|CHAIN='||c.evidence_digest||'|PLATFORM='||a.evidence_digest
                      FROM custody_close c JOIN custody_close a USING(wallet,business_day)
                      WHERE c.wallet=b.wallet AND c.business_day=b.business_day
                        AND c.source_name='CHAIN' AND a.source_name='PLATFORM')
                ELSE b.evidence_digest||p.evidence_digest END
                """));
            s.execute("""
                CREATE FUNCTION custody_seal_credit() RETURNS trigger LANGUAGE plpgsql AS $$
                DECLARE src varchar;
                BEGIN
                  SELECT o.wallet INTO STRICT src FROM operation o JOIN rebalance_order r
                     ON r.firm=o.firm AND r.operation_id=o.id
                     JOIN tenant t ON t.firm=o.firm
                     WHERE o.id=NEW.operation_id AND r.target_wallet=NEW.target_wallet
                       AND o.amount=NEW.amount AND o.digest=NEW.digest FOR UPDATE OF t;
                  IF EXISTS(SELECT 1 FROM book_result WHERE wallet IN (src,NEW.target_wallet)
                     AND business_day=NEW.business_day AND reason='MATCH')
                  THEN RAISE EXCEPTION 'sealed day'; END IF;
                  RETURN NEW;
                END; $$
                """);
            s.execute("CREATE TRIGGER seal_credit BEFORE INSERT ON rebalance_credit FOR EACH ROW EXECUTE FUNCTION custody_seal_credit()");
            s.execute("CREATE TRIGGER prevent_change BEFORE UPDATE OR DELETE OR TRUNCATE ON rebalance_credit FOR EACH STATEMENT EXECUTE FUNCTION custody_append_only()");
        }
    }
}
