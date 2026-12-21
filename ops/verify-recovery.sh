#!/usr/bin/env bash
# Only a new temporary Compose database with synthetic test fixtures.
set -euo pipefail
cd "$(dirname "$0")/.."
export TEST_PASSWORD
TEST_PASSWORD="$(openssl rand -hex 24)"
project="cc-recovery-$(openssl rand -hex 10)"
recovery_compose() { docker compose -p "$project" -f compose.test.yml "$@"; }
recovery_pg() { recovery_compose exec -T pg "$@"; }
trap 'recovery_compose down -v' EXIT
recovery_compose up -d --pull never --wait --wait-timeout 120 pg
mvn -B -o -q -Dtest='ControlsIT,ReservationIT' test
export DRILL_RECEIPT="$PWD/target/$project.receipt"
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
    OR has_table_privilege(current_user,'policy','UPDATE, DELETE, INSERT')
    OR has_table_privilege(current_user,'platform_identity','UPDATE, DELETE, INSERT')
    OR has_column_privilege(current_user,'operation','amount','UPDATE')
    THEN RAISE EXCEPTION 'Overprivileged test runtime'; END IF;
END;
$$;
COMMIT;
SQL
recovery_pg psql -X -qAt -U postgres -v ON_ERROR_STOP=1 < ops/monitor.sql >/dev/null
start=$SECONDS
recovery_pg createdb -U postgres restored
recovery_pg sh -ec 'pg_dump -U postgres -Fc -f /tmp/a9.pgdump postgres
pg_restore -U postgres --exit-on-error -d restored /tmp/a9.pgdump'
snapshot() {
    recovery_pg psql -X -qAt -U postgres -v ON_ERROR_STOP=1 -d "$1" <<'SQL' | shasum -a 256
SELECT to_jsonb(t) FROM tenant t ORDER BY firm;
SELECT to_jsonb(t) FROM policy t ORDER BY firm,network;
SELECT to_jsonb(t) FROM operation t ORDER BY id;
SELECT to_jsonb(t) FROM approval t ORDER BY op_id,actor;
SELECT to_jsonb(t) FROM replay t ORDER BY firm,request_key;
SELECT to_jsonb(t) FROM platform_identity t ORDER BY firm,actor;
SELECT to_jsonb(t) FROM token_revocation t ORDER BY firm,token_id;
SELECT to_jsonb(t) FROM audit_event t ORDER BY seq;
SELECT to_jsonb(t) FROM audit_receipt t ORDER BY seq;
SELECT to_jsonb(t) FROM vault_domain t ORDER BY domain_id;
SELECT to_jsonb(t) FROM vault_reference t ORDER BY domain_id,entity_kind,entity_id,operation_id;
SELECT to_jsonb(t) FROM bridge_projection t ORDER BY domain_id,action_code,entity_key;
SELECT to_jsonb(t) FROM unfreeze_request t ORDER BY id;
SELECT to_jsonb(t) FROM unfreeze_vote t ORDER BY request_id,actor;
SELECT to_jsonb(t) FROM final_rejection t ORDER BY operation_id;
SELECT to_jsonb(t) FROM ops_alert t ORDER BY id;
SQL
}
original="$(snapshot postgres)"
recovered="$(snapshot restored)"
[[ "$original" == "$recovered" ]]
recovery_pg psql -X -qAt -U postgres -v ON_ERROR_STOP=1 -d restored <<'SQL'
DO $$
BEGIN
 IF (SELECT count(*) FROM operation WHERE state='SETTLED') < 7
   OR NOT EXISTS (SELECT 1 FROM operation WHERE state='READY')
   OR NOT EXISTS (SELECT 1 FROM audit_receipt)
   OR NOT EXISTS (SELECT 1 FROM final_rejection)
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
echo "PASS sixteen restored tables, runtime grants and audit trigger. Local dump, restore and checks took $((SECONDS-start)) s"
DRILL_DB=restored mvn -B -o -q -Dtest='RecoveryDrill#reconcile' test
echo 'PASS independent JVM recovered UNKNOWN from restored DB. Synthetic provider, no resubmission, 39 units remaining.'
