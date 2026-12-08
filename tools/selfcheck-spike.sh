#!/bin/sh
# Contract self-check: the frozen tests must FAIL on the bare scaffold and PASS (with the holdout)
# on the hand-written reference slice. Only then may the contract be frozen.
set -u
root=$(cd "$(dirname "$0")/.." && pwd)
run() { # name, dirs...
  name=$1; shift
  docker rm -f "$name" >/dev/null 2>&1
  docker run -d --name "$name" --network none --cap-drop ALL --security-opt no-new-privileges --read-only \
    --tmpfs /workspace:rw,uid=10001,gid=10001,size=1g,exec --tmpfs /pgdata:rw,uid=10001,gid=10001,size=512m \
    --tmpfs /tmp:rw,uid=10001,gid=10001,size=1g,exec --pids-limit 512 --memory 3g --cpus 4 marshal-sandbox:latest >/dev/null
  sleep 4
  for d in "$@"; do tar -C "$d" --exclude=target -cf - . | docker exec -i "$name" tar -xf - -C /workspace; done
  docker exec "$name" sh -c 'mvn -B -o -q test >/tmp/t.log 2>&1; echo exit=$?; grep -hoE "tests=\"[0-9]+\"|failures=\"[0-9]+\"|errors=\"[0-9]+\"|skipped=\"[0-9]+\"" target/surefire-reports/TEST-*contract*.xml target/surefire-reports/TEST-*holdout*.xml 2>/dev/null | tr "\n" " "; echo'
  [ -n "${KEEP:-}" ] || docker rm -f "$name" >/dev/null
}
echo "== scaffold + contract (expect FAIL)"
run marshal-selfcheck-a "$root/app-scaffold" "$root/contract/spike/tests"
echo "== scaffold + reference + contract + holdout (expect PASS)"
run marshal-selfcheck-b "$root/app-scaffold" "$root/contract/spike/reference" "$root/contract/spike/tests" "$root/contract/spike/holdout"
