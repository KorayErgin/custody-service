#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ -z "${JAVA_HOME:-}" && -x /opt/homebrew/opt/openjdk@21/bin/java ]]; then export JAVA_HOME=/opt/homebrew/opt/openjdk@21; fi
export PATH="${JAVA_HOME:?Set JAVA_HOME to Java 21}/bin:$PATH"
mkdir -p target
if [[ "${1:-}" != "--built" || ! -f custody-ui/dist/console.js ]]; then
  (cd custody-ui && npm ci --ignore-scripts --no-audit --no-fund --prefer-offline && npm run build)
fi
if [[ "${1:-}" != "--built" ]]; then
  (cd custody-backend && mvn -B -o -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt -DincludeScope=test)
  (cd custody-bff && mvn -B -o -q package)
fi
export CUSTODY_DEMO=true
CUSTODY_DEMO_SECRET="$(openssl rand -hex 32)"
export CUSTODY_DEMO_SECRET
for port in 18180 18181; do
  if (echo >/dev/tcp/127.0.0.1/$port) 2>/dev/null; then echo "Port $port kullanımda"; exit 1; fi
done
(cd custody-backend && exec java -cp "target/test-classes:target/classes:$(cat target/cp.txt)" studio.custody.core.DemoApplication) >target/backend-demo.log 2>&1 &
backend=$!
bff=""
cleanup_demo(){
  kill "$backend" 2>/dev/null || true
  if [[ -n "$bff" ]]; then kill "$bff" 2>/dev/null || true; fi
}
trap cleanup_demo EXIT
trap 'exit 0' INT TERM
(cd custody-bff && exec java -jar target/custody-bff-0.15.0.jar) >target/bff-demo.log 2>&1 &
bff=$!
for i in {1..60}; do
  if ! kill -0 "$backend" || ! kill -0 "$bff"; then echo 'Başlangıç hatası. target/*-demo.log dosyalarını kontrol edin.'; exit 1; fi
  if curl --noproxy '*' -fsS http://127.0.0.1:18180/bff/operations/overview 2>/dev/null | grep -q '"atlas"\|Atlas Trading'; then
    echo 'Custody Ops http://127.0.0.1:18180'
    while kill -0 "$backend" && kill -0 "$bff"; do sleep 3; done
    exit 1
  fi
  sleep 1
done
echo 'Demo zaman aşımı. target/*-demo.log dosyalarını kontrol edin.'
exit 1
