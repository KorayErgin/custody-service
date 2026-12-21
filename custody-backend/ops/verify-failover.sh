#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
project="cc-pg-drill-$(openssl rand -hex 10)"
export DRILL_ADMIN DRILL_REPLICA
DRILL_ADMIN="$(openssl rand -hex 24)"
DRILL_REPLICA="$(openssl rand -hex 24)"
cluster() { docker compose --env-file /dev/null -p "$project" -f ops/compose.failover.yml "$@"; }
query() { local member="$1"; shift; cluster exec -T -u postgres "$member" timeout 30 psql -X -U postgres -d postgres -qAt -v ON_ERROR_STOP=1 "$@"; }
fail() { echo "FAIL isolated failover: $*" >&2; exit 1; }
trap 'cluster down -v --timeout 10' EXIT
cluster up -d --pull never --wait --wait-timeout 90 primary
query primary <<'SQL'
\getenv pw DRILL_REPLICA
CREATE ROLE replica LOGIN REPLICATION PASSWORD :'pw';
SQL
cluster exec -T -u postgres primary sh -ec 'echo "host replication replica samenet scram-sha-256" >> "$PGDATA/pg_hba.conf"'
query primary -c 'SELECT pg_reload_conf()' >/dev/null
source ops/drill-schema.sh
install_drill_schema
cluster up -d --pull never --wait --wait-timeout 90 standby
[[ "$(query standby -c 'SELECT pg_is_in_recovery()')" == t ]] || fail 'standby not in recovery'
query primary -c "ALTER SYSTEM SET synchronous_standby_names = 'FIRST 1 (drill)'"
query primary -c 'SELECT pg_reload_conf()' >/dev/null
synced="SELECT count(*) FROM pg_stat_replication WHERE application_name='drill' AND state='streaming' AND sync_state='sync'"
deadline=$((SECONDS+30))
until [[ "$(query primary -c "$synced")" == 1 ]]; do
    (( SECONDS < deadline )) || fail 'no synchronous receiver'
    sleep 1
done
query primary <<'SQL'
BEGIN;
SET LOCAL synchronous_commit='remote_apply';
INSERT INTO tenant(firm) VALUES('demo');
INSERT INTO operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created,dispatched,baseline)
 VALUES('tx','demo','transfer','bitcoin','wallet','maker','person','UNKNOWN',60,1,repeat('a',64),'{}',1,2,1);
INSERT INTO audit_event(firm,actor,action_code,ref,ts) VALUES('demo','dispatcher','DISPATCH','tx',2);
INSERT INTO bridge_inbox VALUES('domain','evt',1,'TransferUpdated',convert_to('mock-event','UTF8'),2);
INSERT INTO bridge_outbox VALUES('domain','evt',1,'platform.all',0,2,NULL,NULL);
COMMIT;
SQL
marker="SELECT count(*) FROM operation o JOIN audit_event a ON a.ref=o.id AND a.firm=o.firm
 CROSS JOIN bridge_outbox b JOIN bridge_inbox i USING(domain_id,event_id)
 WHERE exists(select 1 from flyway_schema_history where version='28' and success) AND o.id='tx' AND o.state='UNKNOWN' AND o.amount+o.fee=61 AND a.action_code='DISPATCH'
 AND b.sent_ms IS NULL AND b.topic='platform.all' AND i.raw_body=convert_to('mock-event','UTF8')"
[[ "$(query standby -c "$marker")" == 1 ]] || fail 'remote_apply marker missing'
echo 'PASS synchronous remote_apply with UNKNOWN, reservation, audit, inbox and pending outbox'
old="$(cluster ps -q primary)"
[[ -n "$old" ]] || fail 'primary not running'
stopped() { [[ "$(docker inspect --format '{{.State.Status}}' "$old")" == exited ]]; }
start=$SECONDS
cluster stop --timeout 15 primary
stopped || fail 'old primary not fenced'
[[ "$(query standby -c 'SELECT pg_promote(true,15)')" == t ]] || fail 'promotion timeout'
[[ "$(query standby -c 'SELECT pg_is_in_recovery()')" == f ]] || fail 'still read-only'
[[ "$(query standby -c "$marker")" == 1 ]] || fail 'marker changed'
query standby -c "INSERT INTO audit_event(firm,actor,action_code,ref,ts) VALUES('demo','drill','CHECK','tx',3)"
[[ "$(query standby -c "SELECT count(*) FROM audit_event WHERE action_code='CHECK'")" == 1 ]] || fail 'write not durable'
stopped || fail 'old primary restarted'
echo "PASS old primary stopped, one promoted writer, all markers preserved, new write confirmed, local switchover $((SECONDS-start))s"
