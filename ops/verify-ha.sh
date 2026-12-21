#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
project="cc-ha-$(openssl rand -hex 10)"
scratch="$(mktemp -d "${TMPDIR:-/tmp}/ha-drill.XXXXXXXX")"
export TEST_PASSWORD HA_ATTEST HA_PASSWORD HA_DRILL=isolated-ha HA_RESULT="$scratch/result"
TEST_PASSWORD="$(openssl rand -hex 24)"
HA_ATTEST="$(openssl rand -hex 24)"
HA_PASSWORD="$(openssl rand -hex 24)"
ha_compose() { docker compose -p "$project" -f compose.test.yml "$@"; }
trap 'rm -rf -- "$scratch"; ha_compose down -v' EXIT
ha_compose up -d --pull never --wait --wait-timeout 120 pg
printf "CREATE DATABASE ha_test;\nCREATE ROLE ha_runtime LOGIN PASSWORD '%s';\nCREATE ROLE ha_attestor LOGIN PASSWORD '%s';\n" "$HA_PASSWORD" "$HA_ATTEST" |
    ha_compose exec -T pg psql -X -q -U postgres -v ON_ERROR_STOP=1
mvn -B -o -q -Dtest=HaDrill test
grep '^PASS ' "$HA_RESULT"
