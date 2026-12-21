#!/usr/bin/env bash
# Only a new temporary Compose database with synthetic test fixtures.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
export TEST_PASSWORD
TEST_PASSWORD="$(openssl rand -hex 24)"
project="cc-recovery-$(openssl rand -hex 10)"
recovery_compose() { docker compose -p "$project" -f compose.test.yml "$@"; }
recovery_pg() { recovery_compose exec -T pg "$@"; }
scratch="$(mktemp -d "${TMPDIR:-/tmp}/drill.XXXXXXXX")"
trap 'rm -rf -- "$scratch"; recovery_compose down -v' EXIT
recovery_compose up -d --pull never --wait --wait-timeout 120 pg
mvn -B -o -q -Dtest='ReservationIT' test
export DRILL_RECEIPT="$scratch/provider.receipt"
DRILL_DB=postgres mvn -B -o -q -Dtest='RecoveryDrill#prepare' test
recovery_pg psql -X -U postgres -v ON_ERROR_STOP=1 -c 'CREATE ROLE custody_runtime NOLOGIN'
recovery_pg psql -X -U postgres -v ON_ERROR_STOP=1 -v runtime_role=custody_runtime < ops/runtime-grants.sql
recovery_pg psql -X -U postgres -v ON_ERROR_STOP=1 <<'SQL'
SET ROLE custody_runtime;
BEGIN;
SELECT id FROM audit_gate FOR UPDATE;
SELECT id FROM bridge_gate FOR UPDATE;
SELECT count(*) FROM (SELECT firm FROM tenant FOR UPDATE) t;
INSERT INTO audit_event(firm,actor,action_code,ts) VALUES ('test','recovery','CHECK',1);
DO $$
BEGIN
  IF has_table_privilege(current_user,'audit_event','UPDATE, DELETE, TRUNCATE')
    OR has_any_column_privilege(current_user,'hot_policy','INSERT, UPDATE')
    OR has_any_column_privilege(current_user,'platform_topic','INSERT, UPDATE')
    OR has_column_privilege(current_user,'operation','wallet_mode','UPDATE')
    OR has_table_privilege(current_user,'policy','UPDATE, DELETE, INSERT')
    OR has_table_privilege(current_user,'platform_identity','UPDATE, DELETE, INSERT')
    OR has_table_privilege(current_user,'retention_signature','UPDATE, DELETE, INSERT')
    OR has_table_privilege(current_user,'retention_proof','UPDATE, DELETE, INSERT')
    OR has_table_privilege(current_user,'risk_profile','UPDATE, DELETE, INSERT')
    OR has_table_privilege(current_user,'book_close','UPDATE, DELETE, INSERT')
    OR has_table_privilege(current_user,'provider_close','UPDATE, DELETE, INSERT')
    OR has_column_privilege(current_user,'operation','amount','UPDATE')
    THEN RAISE EXCEPTION 'Overprivileged test runtime'; END IF;
END;
$$;
COMMIT;
SQL
recovery_pg psql -X -qAt -U postgres -v ON_ERROR_STOP=1 < ops/monitor.sql >/dev/null
recovery_pg psql -X -U postgres -v ON_ERROR_STOP=1 <<'SQL'
INSERT INTO tenant(firm) VALUES ('dr-platform');
INSERT INTO policy VALUES ('dr-platform','bitcoin','reserve',100,200,10,1);
INSERT INTO hot_policy VALUES ('dr-platform','bitcoin','online',10,20,2,1);
INSERT INTO vault_domain VALUES ('d','dr-platform','hot');
INSERT INTO platform_topic VALUES ('dr-platform','drill.test');
INSERT INTO bridge_inbox(domain_id,event_id,seq,kind,raw_body,received_ms)
VALUES ('d','e',1,'AccountCreated',convert_to('{"type":"AccountCreated"}','UTF8'),1);
INSERT INTO bridge_outbox(domain_id,event_id,seq,topic,attempts,due_ms,route_firm)
VALUES ('d','e',1,'drill.test',1,0,'dr-platform');
SQL
export DRILL_ARCHIVE="$scratch/original"
mkdir "$DRILL_ARCHIVE"
mvn -B -o -q -Dtest=DrArchiveDrill test
openssl req -x509 -newkey rsa:2048 -nodes -subj /CN=drill -keyout "$scratch/decrypt.pem" -out "$scratch/cert.pem" -days 1 2>/dev/null
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$scratch/sign.pem" 2>/dev/null
openssl pkey -in "$scratch/sign.pem" -pubout -out "$scratch/verify.pem"
export DR_QUIESCED=yes DR_RTO_SECONDS="${DR_RTO_SECONDS:-180}" DR_RPO_SECONDS="${DR_RPO_SECONDS:-300}"
PGDATABASE=postgres DR_TEST_PROJECT="$project" ./ops/dr.sh backup "$scratch/bundle" "$DRILL_ARCHIVE" "$scratch/cert.pem" "$scratch/sign.pem"
start=$SECONDS
recovery_compose down -v
project="cc-recovery-$(openssl rand -hex 10)"
recovery_compose up -d --pull never --wait --wait-timeout 120 pg
recovery_pg createdb -U postgres restored
export DR_TEST_PROJECT="$project" DR_CONFIRM_TARGET=RESTORE:restored PGDATABASE=restored
restore_copy(){ ./ops/dr.sh restore "$1" "$scratch/restored-audit" "$scratch/decrypt.pem" "$scratch/verify.pem"; }
cp -R "$scratch/bundle" "$scratch/damaged"
printf x >> "$scratch/damaged/archive.cms"
if restore_copy "$scratch/damaged" > "$scratch/bad.log" 2>&1; then exit 1; fi
grep -q 'bad backup signature' "$scratch/bad.log"
echo "PASS corrupted copy blocked"
restore_copy "$scratch/bundle"
unset PGDATABASE
recovery_pg psql -X -U postgres -d restored -v ON_ERROR_STOP=1 -c 'CREATE ROLE custody_runtime NOLOGIN'
recovery_pg psql -X -U postgres -d restored -v ON_ERROR_STOP=1 -v runtime_role=custody_runtime < ops/runtime-grants.sql
recovery_pg psql -X -qAt -U postgres -v ON_ERROR_STOP=1 -d restored <<'SQL'
DO $$
BEGIN
 IF (SELECT count(*) FROM operation WHERE state='SETTLED') < 7
   OR NOT EXISTS (SELECT 1 FROM operation WHERE state='READY')
   OR NOT EXISTS (SELECT 1 FROM audit_receipt)
   OR NOT EXISTS (SELECT 1 FROM final_rejection)
   OR NOT EXISTS (SELECT 1 FROM book_result WHERE reason='MATCH')
   OR NOT EXISTS (SELECT 1 FROM settlement_record)
   OR NOT EXISTS (SELECT 1 FROM bridge_outbox o JOIN bridge_inbox i USING(domain_id,event_id)
                  JOIN vault_domain d ON d.domain_id=o.domain_id AND d.firm=o.route_firm
                  JOIN platform_topic t ON t.firm=d.firm AND t.topic=o.topic
                  JOIN hot_policy h ON h.firm=d.firm AND h.network='bitcoin'
                  WHERE o.route_firm='dr-platform' AND d.wallet_mode='hot' AND o.sent_ms IS NULL AND o.topic='drill.test' AND octet_length(i.raw_body)>0)
 THEN RAISE EXCEPTION 'Expected recovery fixtures missing'; END IF;
 BEGIN
   UPDATE audit_event SET actor=actor WHERE false;
   RAISE EXCEPTION 'Audit trigger missing';
 EXCEPTION WHEN insufficient_privilege THEN NULL;
 END;
END;
$$;
SELECT state,count(*) FROM operation GROUP BY state ORDER BY state;
SQL
DRILL_DB=restored mvn -B -o -q -Dtest='RecoveryDrill#reconcile' test
echo 'PASS independent JVM recovered UNKNOWN from restored DB. Synthetic provider, no resubmission, 39 units remaining.'
elapsed=$((SECONDS-start))
(( elapsed <= DR_RTO_SECONDS )) || { echo "FAIL recovery took ${elapsed}s" >&2; exit 1; }
echo "PASS local recovery including cluster replacement and JVM reconciliation ${elapsed}s"
