#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
export TEST_PASSWORD
TEST_PASSWORD="$(openssl rand -hex 24)"
project="cc-capacity-$(openssl rand -hex 10)"
capacity_compose() { docker compose -p "$project" -f compose.test.yml "$@"; }
trap 'capacity_compose down -v' EXIT
capacity_compose up -d --pull never --wait --wait-timeout 120 pg
mvn -B -o -q -DargLine=-Xmx640m -Dtest=CapacityDrill test
