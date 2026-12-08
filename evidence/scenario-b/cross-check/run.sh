#!/bin/sh
# Runs one test file against one workspace bundle, offline, in the hardened sandbox image (same flags as the
# gates). usage: run.sh <workspace.bundle> <test.java> <label>
set -eu
here=$(cd "$(dirname "$0")" && pwd)
bundle=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
test=$(cd "$(dirname "$2")" && pwd)/$(basename "$2")
name=$(basename "$2" .java)
out="$here/results/$3"
rm -rf "${out:?}"; mkdir -p "$out"; chmod 777 "$out"
docker run --rm --network none --cap-drop ALL --security-opt no-new-privileges --read-only \
  --tmpfs /workspace:rw,uid=10001,gid=10001,size=1g,exec --tmpfs /pgdata:rw,uid=10001,gid=10001,size=512m \
  --tmpfs /tmp:rw,uid=10001,gid=10001,size=1g,exec --memory 3g --cpus 4 \
  -v "$bundle:/in/ws.bundle:ro" -v "$test:/in/$name.java:ro" -v "$out:/out" \
  --entrypoint sh marshal-sandbox:latest -c "
  set -e; pg-up
  git init -q /workspace/ws && cd /workspace/ws && git fetch -q /in/ws.bundle 'HEAD:refs/heads/run' && git checkout -q run
  mkdir -p src/test/java/app/shortlink/review && cp /in/$name.java src/test/java/app/shortlink/review/
  mvn -B -o -ntp test -Dtest=$name -Dsurefire.failIfNoSpecifiedTests=false >/out/mvn.log 2>&1 || true
  cp target/surefire-reports/*$name* /out/ 2>/dev/null || true"
grep -h "Tests run" "$out"/*.txt 2>/dev/null || tail -30 "$out/mvn.log"
