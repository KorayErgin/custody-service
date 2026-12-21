#!/usr/bin/env bash
# Offline (quiesced) PostgreSQL + external audit archive. Requires trusted local PG tools.
set -euo pipefail
umask 077
fail(){ echo "DR BLOCKED: $*" >&2; exit 1; }
[[ $# -eq 5 ]] || fail "usage: dr.sh backup|restore BUNDLE AUDIT_DIR RECIPIENT_CERT_OR_PRIVATE_KEY SIGNING_KEY_OR_VERIFY_KEY"
mode=$1; bundle=$2; archive=$3; recipient=$4; signing=$5
[[ "$bundle" = /* && "$archive" = /* && "$bundle" != "$archive" ]] || fail "distinct absolute paths required"
[[ "${PGDATABASE:-}" =~ ^[a-zA-Z][a-zA-Z0-9_]*$ ]] || fail "explicit local PGDATABASE required"
[[ "${DR_QUIESCED:-}" == yes ]] || fail "quiesce all writers first"
[[ -s "$recipient" && -s "$signing" ]] || fail "missing key material"
scratch="$(mktemp -d "${TMPDIR:-/tmp}/custody-dr.XXXXXXXX")"
trap 'rm -rf -- "$scratch"' EXIT
start="$(date +%s)"
pg_tool(){
    if [[ -n "${DR_TEST_PROJECT:-}" ]]; then
        [[ "$DR_TEST_PROJECT" =~ ^cc-recovery-[[:xdigit:]]{20}$ ]] || fail "invalid drill project"
        docker compose -p "$DR_TEST_PROJECT" -f "$(dirname "$0")/../compose.test.yml" exec -T pg "$@" -U postgres -d "$PGDATABASE"
    else
        "$@" -d "$PGDATABASE"
    fi
}
query(){ pg_tool psql -X -qAt -v ON_ERROR_STOP=1 "$@"; }
identity(){
    local cluster
    cluster="$(query -c "select system_identifier from pg_control_system()")" || fail "cannot identify cluster"
    [[ "$cluster" =~ ^[0-9]+$ ]] || fail "invalid cluster identity"
    echo "$cluster"
}
# Canonical, ordered rows and sequence state. Empty relations have a separate marker.
snapshot(){
    query <<'SQL' | shasum -a 256 | awk '{print $1}'
SET TIME ZONE 'UTC';
SET search_path TO pg_catalog;
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT format('SELECT %L; SELECT to_jsonb(t)::text FROM public.%I t ORDER BY to_jsonb(t)::text COLLATE "C";',
              tablename,tablename)
FROM pg_tables WHERE schemaname='public' ORDER BY tablename COLLATE "C"
\gexec
SELECT format('SELECT %L,last_value,is_called FROM public.%I;',sequencename,sequencename)
FROM pg_sequences WHERE schemaname='public' ORDER BY sequencename COLLATE "C"
\gexec
COMMIT;
SQL
}
check_archive(){
    local dir=$1 seq hash got
    [[ -d "$dir" && ! -L "$dir" ]] || fail "archive missing"
    query -c "select seq,digest from audit_receipt order by seq" > "$scratch/receipts"
    [[ -s "$scratch/receipts" ]] || fail "no audit receipts"
    [[ "$(query -c 'select count(*) from audit_event e left join audit_receipt r using(seq) where r.seq is null')" == 0 ]] || fail "unarchived events"
    while IFS='|' read -r seq hash; do
        [[ "$seq" =~ ^[0-9]+$ && -f "$dir/$seq.json" && ! -L "$dir/$seq.json" ]] || fail "missing evidence"
        got="$(shasum -a 256 < "$dir/$seq.json" | awk '{print $1}')"
        [[ "$got" == "$hash" ]] || fail "audit receipt mismatch"
    done < "$scratch/receipts"
}
case "$mode" in
 backup)
    [[ ! -e "$bundle" && ! -L "$bundle" ]] || fail "bundle already exists"
    mkdir "$bundle"
    mkdir "$scratch/records"
    echo "$start" > "$scratch/records/epoch"
    identity > "$scratch/records/source"
    snapshot > "$scratch/records/checksum"
    pg_tool pg_dump -Fc > "$scratch/records/db.dump"
    mkdir "$scratch/records/audit"
    check_archive "$archive"
    while IFS='|' read -r seq hash; do
        cp "$archive/$seq.json" "$scratch/records/audit/$seq.json"
    done < "$scratch/receipts"
    check_archive "$scratch/records/audit"
    [[ "$(snapshot)" == "$(cat "$scratch/records/checksum")" ]] || fail "source changed during backup"
    COPYFILE_DISABLE=1 tar -C "$scratch/records" -cf - epoch source checksum db.dump audit |
        openssl cms -encrypt -binary -aes-256-cbc -stream -outform DER -out "$bundle/archive.cms" "$recipient"
    openssl dgst -sha256 -sign "$signing" -out "$bundle/archive.sig" "$bundle/archive.cms"
    echo "PASS encrypted signed snapshot, $(wc -l < "$scratch/receipts") audit files"
    ;;
 restore)
    [[ "${DR_CONFIRM_TARGET:-}" == "RESTORE:$PGDATABASE" ]] || fail "target approval missing"
    [[ ! -e "$archive" && ! -L "$archive" ]] || fail "destination archive exists"
    for bound in "${DR_RPO_SECONDS:-}" "${DR_RTO_SECONDS:-}"; do
        [[ "$bound" =~ ^[1-9][0-9]{0,8}$ ]] || fail "positive recovery bounds required"
    done
    cp "$bundle/archive.cms" "$scratch/archive.cms"
    openssl dgst -sha256 -verify "$signing" -signature "$bundle/archive.sig" "$scratch/archive.cms" >/dev/null || fail "bad backup signature"
    mkdir "$scratch/restored"
    openssl cms -decrypt -binary -inform DER -inkey "$recipient" -in "$scratch/archive.cms" |
        tar -xf - -C "$scratch/restored"
    pkg="$scratch/restored"
    epoch="$(cat "$pkg/epoch")"
    [[ "$epoch" =~ ^[0-9]{10}$ ]] || fail "bad snapshot time"
    age=$((start-epoch))
    ((age>=0 && age<=DR_RPO_SECONDS)) || fail "snapshot exceeds RPO budget"
    target="$(identity)"
    source_id="$(cat "$pkg/source")"
    [[ "$source_id" =~ ^[0-9]+$ && "$target" != "$source_id" ]] || fail "restore requires independent cluster"
    empty="$(query <<'SQL'
SELECT NOT EXISTS (
    SELECT 1 FROM pg_namespace n WHERE n.nspname !~ '^pg_' AND n.nspname NOT IN ('public','information_schema')
    UNION ALL SELECT 1 FROM pg_class WHERE relnamespace='public'::regnamespace
    UNION ALL SELECT 1 FROM pg_proc WHERE pronamespace='public'::regnamespace
    UNION ALL SELECT 1 FROM pg_type WHERE typnamespace='public'::regnamespace
    UNION ALL SELECT 1 FROM pg_extension WHERE extname <> 'plpgsql'
    UNION ALL SELECT 1 FROM pg_largeobject_metadata
    UNION ALL SELECT 1 FROM pg_event_trigger
);
SQL
)"
    [[ "$empty" == t ]] || fail "target has existing objects"
    mkdir "$archive"
    pg_tool pg_restore --no-owner --no-acl --exit-on-error --single-transaction < "$pkg/db.dump"
    [[ "$(snapshot)" == "$(cat "$pkg/checksum")" ]] || fail "database mismatch"
    cp -R "$pkg/audit/." "$archive/"
    check_archive "$archive"
    elapsed=$(( $(date +%s)-start ))
    ((elapsed>=0 && elapsed<=DR_RTO_SECONDS)) || fail "restore exceeds RTO budget"
    echo "PASS restored $(query -c "select count(*) from pg_tables where schemaname='public'") tables, sequences, audit files. Snapshot age ${age}s, restore ${elapsed}s"
    ;;
 *) fail "unknown mode";;
esac
