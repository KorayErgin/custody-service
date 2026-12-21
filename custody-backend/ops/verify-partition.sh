#!/usr/bin/env bash
# Local test only. No production credentials, ports or existing service names.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
project="cc-partition-$(openssl rand -hex 10)"
export DRILL_ADMIN DRILL_REPLICA
DRILL_ADMIN="$(openssl rand -hex 24)"
DRILL_REPLICA="$(openssl rand -hex 24)"
cluster() { docker compose --env-file /dev/null -p "$project" -f ops/compose.failover.yml "$@"; }
query() {
    local member="$1"
    shift
    cluster exec -T -u postgres "$member" timeout 60 psql -X -U postgres -d postgres -qAt -v ON_ERROR_STOP=1 "$@"
}
fail() { echo "FAIL partition: $*" >&2; exit 1; }
await_value() {
    local until_second=$((SECONDS+$4))
    until [[ "$(query "$1" -c "$2")" == "$3" ]]; do
        (( SECONDS < until_second )) || fail "$5"
        sleep 1
    done
}
scratch="$(mktemp -d "${TMPDIR:-/tmp}/partition.XXXXXXXX")"
client=''
cleanup() {
    if [[ -n "$client" ]]; then kill "$client" 2>/dev/null || true; wait "$client" || true; fi
    rm -f "$scratch/answer"
    rmdir "$scratch"
    cluster down -v --timeout 10
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
cluster up -d --pull never --wait --wait-timeout 90 primary
query primary <<'SQL'
\getenv pw DRILL_REPLICA
CREATE ROLE replica LOGIN REPLICATION PASSWORD :'pw';
ALTER SYSTEM SET wal_sender_timeout='6s';
ALTER SYSTEM SET wal_receiver_timeout='6s';
SQL
cluster exec -T -u postgres primary sh -ec 'echo "host replication replica samenet scram-sha-256" >> "$PGDATA/pg_hba.conf"'
query primary -c 'SELECT pg_reload_conf()' >/dev/null
source ops/drill-schema.sh
install_drill_schema
cluster up -d --pull never --wait --wait-timeout 90 standby
query primary -c "ALTER SYSTEM SET synchronous_standby_names = 'FIRST 1 (drill)'"
query primary -c 'SELECT pg_reload_conf()' >/dev/null
sync_sql="SELECT count(*) FROM pg_stat_replication WHERE application_name='drill' AND state='streaming' AND sync_state='sync'"
await_value primary "$sync_sql" 1 30 'no sync standby'
query primary <<'SQL'
BEGIN;
SET LOCAL synchronous_commit='remote_apply';
INSERT INTO tenant(firm) VALUES('before');
COMMIT;
SQL
baseline="SELECT count(*) FROM tenant WHERE firm='before'"
[[ "$(query standby -c "$baseline")" == 1 ]] || fail 'initial write missing'

member="$(cluster ps -q standby)"
network="$(docker network inspect --format '{{.Id}}' "${project}_default")"
[[ "$network" =~ ^[0-9a-f]{64}$ && "$member" =~ ^[0-9a-f]{12,64}$ ]] || fail 'invalid test identifiers'
[[ "$(docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}' "$member")" == "$project" ]] || fail 'wrong container'
[[ "$(docker network inspect --format '{{.Internal}}/{{index .Labels "com.docker.compose.project"}}' "$network")" == "true/$project" ]] || fail 'wrong network'
start=$SECONDS
docker network disconnect "$network" "$member"
await_value primary 'SELECT count(*) FROM pg_stat_replication' 0 20 'replica stayed connected'
readonly_sql="SELECT pg_is_in_recovery() AND current_setting('transaction_read_only')='on'"
[[ "$(query standby -c "$readonly_sql")" == t ]] || fail 'standby writable'
[[ "$(query standby -c "$baseline")" == 1 ]] || fail 'baseline lost during partition'
query primary > "$scratch/answer" <<'SQL' &
SET application_name='partition_probe';
BEGIN;
SET LOCAL synchronous_commit='remote_apply';
INSERT INTO operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,dispatched,baseline)
 VALUES('once','before','transfer','bitcoin','wallet','maker','person','UNKNOWN',60,1,repeat('a',64),'{}',1,2,1);
INSERT INTO audit_event(firm,actor,action_code,ref,ts) VALUES('before','dispatcher','DISPATCH','once',2);
INSERT INTO bridge_inbox VALUES('domain','evt',1,'TransferUpdated',convert_to('mock-event','UTF8'),2);
INSERT INTO bridge_outbox VALUES('domain','evt',1,'platform.all',0,2,NULL,NULL);
COMMIT;
SELECT 'ack';
SQL
client=$!
waiting="SELECT count(*) FROM pg_stat_activity WHERE application_name='partition_probe' AND wait_event='SyncRep'"
await_value primary "$waiting" 1 12 'commit did not wait for synchronous replica'
sleep 2
[[ "$(query primary -c "$waiting")" == 1 && ! -s "$scratch/answer" ]] || fail 'client acknowledged too early'
[[ "$(query standby -c "SELECT count(*) FROM operation WHERE id='once'")" == 0 ]] || fail 'unexpected replication while disconnected'
echo "PASS isolated standby read-only; remote_apply waiting in SyncRep without client acknowledgment"
healing=$SECONDS
docker network connect --alias standby "$network" "$member"
await_value primary "$sync_sql" 1 35 'stream not restored'
wait "$client" || fail 'commit client failed'
client=''
[[ "$(cat "$scratch/answer")" == ack ]] || fail 'expected one acknowledgment'
marker="SELECT count(*) FROM operation o JOIN audit_event a ON a.ref=o.id AND a.firm=o.firm
 CROSS JOIN bridge_outbox b JOIN bridge_inbox i USING(domain_id,event_id)
 WHERE exists(select 1 from flyway_schema_history where version='28' and success) AND o.id='once' AND o.state='UNKNOWN' AND o.amount+o.fee=61 AND a.action_code='DISPATCH'
 AND b.sent_ms IS NULL AND b.topic='platform.all' AND i.raw_body=convert_to('mock-event','UTF8')"
for node in primary standby; do
    [[ "$(query "$node" -c "$baseline")" == 1 && "$(query "$node" -c "$marker")" == 1 ]] || fail 'missing or duplicate records'
done
[[ "$(query standby -c "$readonly_sql")" == t ]] || fail 'standby role changed'
echo "PASS one acknowledgment; both nodes retain baseline, UNKNOWN, reservation, audit and pending outbox; reconnect and verification $((SECONDS-healing))s; total $((SECONDS-start))s"
