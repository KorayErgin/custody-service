#!/usr/bin/env bash
# Local, disposable, loopback-only test services. Requires Docker Compose v2 and JDK 21.
set -euo pipefail
cd "$(dirname "$0")"
runs=${RUNS:-1}
[[ "$runs" =~ ^[1-9][0-9]*$ ]] || { echo 'RUNS must be a positive integer' >&2; exit 2; }

project=''
compose() { docker compose -p "$project" -f compose.test.yml "$@"; }
cleanup() {
    if [[ -n "$project" ]]; then
        compose down -v --timeout 10
        project=''
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
for ((i=1; i<=runs; ++i)); do
    echo "Local acceptance $i/$runs"
    TEST_PASSWORD="$(openssl rand -hex 24)"
    export TEST_PASSWORD
    project="cc-verify-$(openssl rand -hex 10)"
    compose up -d --wait --wait-timeout 150 --pull never
    mvn -o -B -Dtest='*Test,*IT' package
    cleanup
    echo "Local acceptance passed $i/$runs"
done
