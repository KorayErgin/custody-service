# Source only in verify-failover/partition with isolated compose project and query helper.
install_drill_schema() (
    set -euo pipefail
    export TEST_PASSWORD CUSTODY_SCHEMA_DRILL=isolated
    TEST_PASSWORD="$(openssl rand -hex 24)"
    scratch_pg() { docker compose --env-file /dev/null -p "${project}-schema" -f compose.test.yml "$@"; }
    trap 'scratch_pg down -v --timeout 10' EXIT
    scratch_pg up -d --pull never --wait --wait-timeout 90 pg
    scratch_pg exec -T pg createdb -U postgres drill_schema
    mvn -B -o -q -Dtest=DrillSchema test
    scratch_pg exec -T pg pg_dump -U postgres -d drill_schema --no-owner --no-privileges | query primary >/dev/null
    [[ "$(query primary -c "select count(*) from flyway_schema_history where success and version='28'")" == 1 ]] || fail 'schema not current'
    echo 'PASS Flyway migrations including V28 restored on isolated primary'
)
