#!/bin/sh
# Runs CrossCheckHttpTest against one workspace bundle, offline, in the hardened sandbox image
# (same flags as the gates). usage: run.sh <workspace.bundle> <label>
set -eu
here=$(cd "$(dirname "$0")" && pwd)
bundle=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
out="$here/results/$2"
rm -rf "$out"; mkdir -p "$out"; chmod 777 "$out"
docker run --rm --network none --cap-drop ALL --security-opt no-new-privileges --read-only \
  --tmpfs /workspace:rw,uid=10001,gid=10001,size=1g,exec --tmpfs /pgdata:rw,uid=10001,gid=10001,size=512m \
  --tmpfs /tmp:rw,uid=10001,gid=10001,size=1g,exec --memory 3g --cpus 4 \
  -v "$bundle:/in/ws.bundle:ro" -v "$here/CrossCheckHttpTest.java:/in/CrossCheckHttpTest.java:ro" -v "$out:/out" \
  --entrypoint sh marshal-sandbox:latest -c '
  set -e; pg-up
  git clone -q /in/ws.bundle /workspace/ws && cd /workspace/ws
  cp /in/CrossCheckHttpTest.java src/test/java/app/shortlink/contract/
  mvn -B -o -ntp test -Dtest=CrossCheckHttpTest -Dsurefire.failIfNoSpecifiedTests=false >/out/mvn.log 2>&1 || true
  cp target/surefire-reports/*CrossCheck* /out/ 2>/dev/null || true'
grep -h "Tests run" "$out"/*.txt 2>/dev/null || tail -30 "$out/mvn.log"
