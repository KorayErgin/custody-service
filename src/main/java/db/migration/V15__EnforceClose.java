package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Independent check at write time. The application cannot manufacture a passing
 * checkpoint without both feeds, a continuous series and an exact debit set. */
public final class V15__EnforceClose extends BaseJavaMigration {
    @Override public Integer getChecksum(){return 1;}
    @Override public void migrate(Context context) throws Exception {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName()))return;
        try(var s=connection.createStatement()){
            s.execute("""
              CREATE FUNCTION custody_verify_close() RETURNS trigger LANGUAGE plpgsql AS $$
              DECLARE
                prev_day date; prev_balance numeric; prev_version bigint; boundary bigint;
                incoming numeric; spent numeric; matched bigint; settled bigint;
              BEGIN
                IF NEW.reason <> 'MATCH' THEN RETURN NEW; END IF;
                SELECT business_day+1,actual,provider_version INTO prev_day,prev_balance,prev_version
                FROM book_result WHERE wallet=NEW.wallet AND reason='MATCH' AND business_day<NEW.business_day ORDER BY business_day DESC LIMIT 1;
                IF NOT FOUND THEN
                  SELECT start_day,opening,start_version INTO STRICT prev_day,prev_balance,prev_version
                  FROM book_scope WHERE wallet=NEW.wallet;
                END IF;
                boundary := extract(epoch from ((NEW.business_day+1)::timestamp AT TIME ZONE 'UTC'));
                IF NEW.business_day<>prev_day OR NEW.checked_at<boundary OR NEW.actual IS NULL
                   OR NEW.expected IS DISTINCT FROM NEW.actual OR NEW.provider_version IS NULL
                   OR NEW.provider_version<prev_version OR NEW.evidence IS NULL
                THEN RAISE EXCEPTION 'non-contiguous close'; END IF;
                SELECT b.credits INTO STRICT incoming FROM book_close b JOIN provider_close p USING(wallet,business_day)
                WHERE b.wallet=NEW.wallet AND b.business_day=NEW.business_day
                  AND b.closing=NEW.actual AND p.units=NEW.actual
                  AND b.provider_version=NEW.provider_version AND p.provider_version=NEW.provider_version
                  AND b.evidence_digest ~ '^[0-9a-f]{64}$' AND p.evidence_digest ~ '^[0-9a-f]{64}$'
                  AND b.evidence_digest<>p.evidence_digest
                  AND encode(sha256(convert_to(b.evidence_digest||p.evidence_digest,'UTF8')),'hex')=NEW.evidence;
                IF EXISTS(SELECT 1 FROM operation o LEFT JOIN settlement_record s ON s.operation_id=o.id
                     WHERE o.wallet=NEW.wallet AND o.kind='transfer' AND
                       ((o.state='UNKNOWN' AND coalesce(o.dispatched,o.created)<boundary) OR
                        (s.recorded_at<boundary AND s.settlement_version>NEW.provider_version)))
                THEN RAISE EXCEPTION 'incomplete settlement evidence'; END IF;
                SELECT count(*),count(d.operation_id),coalesce(sum(o.amount+d.actual_fee),0)
                  INTO settled,matched,spent FROM operation o JOIN settlement_record s ON s.operation_id=o.id
                  LEFT JOIN book_debit d ON d.operation_id=o.id AND d.wallet=o.wallet
                     AND d.business_day=NEW.business_day AND d.amount=o.amount AND d.digest=o.digest AND d.actual_fee<=o.fee
                  WHERE o.wallet=NEW.wallet AND o.kind='transfer' AND o.state='SETTLED'
                    AND s.settlement_version>prev_version AND s.settlement_version<=NEW.provider_version;
                IF matched<>settled OR matched<>(SELECT count(*) FROM book_debit WHERE wallet=NEW.wallet
                   AND business_day=NEW.business_day) OR prev_balance+incoming-spent<>NEW.actual
                   OR (prev_version=NEW.provider_version AND incoming<>0)
                THEN RAISE EXCEPTION 'unbalanced close'; END IF;
                RETURN NEW;
              END; $$
              """);
            // Verify every previously accepted cut without rewriting any sealed history.
            s.execute("CREATE TEMP TABLE prior_cuts (LIKE book_result) ON COMMIT DROP");
            s.execute("CREATE TRIGGER recheck BEFORE INSERT ON prior_cuts FOR EACH ROW EXECUTE FUNCTION custody_verify_close()");
            s.execute("INSERT INTO prior_cuts SELECT * FROM book_result WHERE reason='MATCH' ORDER BY wallet,business_day");
            s.execute("""
              CREATE TRIGGER verify_close BEFORE INSERT OR UPDATE ON book_result
              FOR EACH ROW EXECUTE FUNCTION custody_verify_close()
              """);
        }
    }
}
