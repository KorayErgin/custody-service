package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Validate before the immutable insert. Retain every rejected pre-upgrade row. */
public final class V26__ValidateCredit extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var c=context.getConnection();
        try(var s=c.createStatement()){
            if("H2".equals(c.getMetaData().getDatabaseProductName())){
                s.execute("""
                    ALTER TABLE rebalance_credit ADD CONSTRAINT credit_format CHECK
                    (length(evidence_digest)=64 AND regexp_like(evidence_digest,'^[0-9a-f]{64}$')
                     AND evidence_digest<>digest)
                    """);
                return;
            }
            if(!"PostgreSQL".equals(c.getMetaData().getDatabaseProductName()) || c.getAutoCommit())
                throw new IllegalStateException("Transactional PostgreSQL migration required");
            // Fail immediately on live traffic. All locks survive until Flyway commits.
            s.execute("LOCK TABLE rebalance_credit IN ACCESS EXCLUSIVE MODE NOWAIT");
            s.execute("LOCK TABLE book_result,book_close,provider_close,operation IN SHARE MODE NOWAIT");
            s.execute("""
                CREATE TABLE rebalance_credit_quarantine (
                    LIKE rebalance_credit INCLUDING DEFAULTS,
                    PRIMARY KEY(operation_id),
                    archived_at timestamptz NOT NULL DEFAULT transaction_timestamp(),
                    archived_by text NOT NULL DEFAULT current_user,
                    reason text NOT NULL DEFAULT 'INVALID_CREDIT_PROOF_V25'
                )
                """);
            s.execute("""
                CREATE TRIGGER prevent_change BEFORE UPDATE OR DELETE OR TRUNCATE
                ON rebalance_credit_quarantine FOR EACH STATEMENT EXECUTE FUNCTION custody_append_only()
                """);
            // No other session can see the temporary trigger state, including on rollback.
            s.execute("ALTER TABLE rebalance_credit DISABLE TRIGGER prevent_change");
            s.execute("""
                WITH removed AS (
                  DELETE FROM rebalance_credit x USING operation o
                  WHERE o.id=x.operation_id AND
                    (x.evidence_digest !~ '^[0-9a-f]{64}$' OR x.evidence_digest=x.digest
                     OR EXISTS (SELECT 1 FROM book_close b WHERE b.wallet=x.target_wallet
                        AND b.business_day=x.business_day AND b.evidence_digest=x.evidence_digest)
                     OR EXISTS (SELECT 1 FROM provider_close p WHERE p.wallet=x.target_wallet
                        AND p.business_day=x.business_day AND p.evidence_digest=x.evidence_digest))
                    AND NOT EXISTS (SELECT 1 FROM book_result r WHERE r.wallet IN (o.wallet,x.target_wallet)
                        AND r.business_day=x.business_day AND r.reason='MATCH')
                  RETURNING x.operation_id,x.target_wallet,x.business_day,x.amount,x.digest,x.evidence_digest
                )
                INSERT INTO rebalance_credit_quarantine
                  (operation_id,target_wallet,business_day,amount,digest,evidence_digest) SELECT * FROM removed
                """);
            s.execute("ALTER TABLE rebalance_credit ENABLE TRIGGER prevent_change");
            // seal_credit runs first and holds the tenant lock. Keep the check at insert time
            // so pg_restore can reproduce even a historically invalid, already sealed day.
            s.execute("""
                CREATE FUNCTION custody_validate_credit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.evidence_digest !~ '^[0-9a-f]{64}$' OR NEW.evidence_digest=NEW.digest
                       OR EXISTS (SELECT 1 FROM book_close b WHERE b.wallet=NEW.target_wallet
                         AND b.business_day=NEW.business_day AND b.evidence_digest=NEW.evidence_digest)
                       OR EXISTS (SELECT 1 FROM provider_close p WHERE p.wallet=NEW.target_wallet
                         AND p.business_day=NEW.business_day AND p.evidence_digest=NEW.evidence_digest)
                    THEN RAISE EXCEPTION 'invalid credit evidence' USING ERRCODE='23514'; END IF;
                    RETURN NEW;
                END; $$
                """);
            s.execute("""
                CREATE TRIGGER validate_credit BEFORE INSERT ON rebalance_credit
                FOR EACH ROW EXECUTE FUNCTION custody_validate_credit()
                """);
        }
    }
}
