#!/bin/sh
# SPIKE: one implementer session (headless Claude Code, gateway as the only tool) against the frozen
# spike contract, then the gates: full verify, executed-manifest check, holdout in a fresh sandbox.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
model=${MODEL:-claude-opus-5-5}
id=spike-$(date -u +%Y%m%dT%H%M%SZ)
run="$root/runs/$id"; mkdir -p "$run"
ctr="marshal-$id"
cp "$root/orchestrator/target/marshal.jar" "$run/marshal.jar"  # pin the gateway build this run uses
sha256sum "$run/marshal.jar" > "$run/marshal.jar.sha256"
docker run -d --name "$ctr" --network none --cap-drop ALL --security-opt no-new-privileges --read-only \
  --tmpfs /workspace:rw,uid=10001,gid=10001,size=1g,exec --tmpfs /pgdata:rw,uid=10001,gid=10001,size=512m \
  --tmpfs /tmp:rw,uid=10001,gid=10001,size=1g,exec --pids-limit 512 --memory 3g --cpus 4 marshal-sandbox:latest >/dev/null
sleep 4
for d in "$root/app-scaffold" "$root/contract/spike/tests"; do tar -C "$d" --exclude=target -cf - . | docker exec -i "$ctr" tar -xf - -C /workspace; done
docker exec "$ctr" sh -c 'cd /workspace && git init -q && git add -A && git -c user.name=marshal -c user.email=marshal@localhost commit -qm base && git tag base'
cat > "$run/mcp.json" <<JSON
{"mcpServers":{"marshal":{"type":"stdio","command":"java","args":["-jar","$run/marshal.jar","gateway","--container","$ctr","--role","implementer","--journal","$run/gateway.jsonl","--log-dir","$run/logs"]}}}
JSON
task="$(cat "$root/contract/spike/SPEC.md")"
cwd=$(mktemp -d)
echo "run=$id model=$model claude=$(claude --version)" | tee "$run/meta.txt"
start=$(date +%s)
( cd "$cwd" && DISABLE_AUTOUPDATER=1 timeout 3600 claude -p "Implement this specification in the workspace.

$task" \
  --system-prompt "$(cat "$root/prompts/implementer.v1.md")" \
  --model "$model" --tools "" --strict-mcp-config --mcp-config "$run/mcp.json" \
  --allowedTools "mcp__marshal__read_file,mcp__marshal__list_files,mcp__marshal__grep,mcp__marshal__create_file,mcp__marshal__str_replace_edit,mcp__marshal__delete_file,mcp__marshal__build,mcp__marshal__run_tests,mcp__marshal__dispute_test,mcp__marshal__finish" \
  --setting-sources project --no-session-persistence --output-format stream-json --verbose \
  > "$run/agent.stream.jsonl" 2> "$run/agent.stderr" ) || echo "agent exit=$?"
echo "agent_seconds=$(( $(date +%s) - start ))" | tee -a "$run/meta.txt"
rm -rf "$cwd"
docker exec "$ctr" sh -c 'cd /workspace && git add -A && git -c user.name=marshal -c user.email=marshal@localhost diff --cached --stat base' > "$run/diffstat.txt" || true
docker exec "$ctr" sh -c 'cd /workspace && git diff --cached base' > "$run/diff.patch" || true
echo "== gate: full verify"
docker exec "$ctr" sh -c 'cd /workspace && rm -rf target/surefire-reports && mvn -B -o -q verify > /tmp/verify.log 2>&1; echo verify_exit=$?' | tee -a "$run/meta.txt"
echo "== gate: holdout in fresh sandbox"
h="$ctr-holdout"
docker run -d --name "$h" --network none --cap-drop ALL --security-opt no-new-privileges --read-only \
  --tmpfs /workspace:rw,uid=10001,gid=10001,size=1g,exec --tmpfs /pgdata:rw,uid=10001,gid=10001,size=512m \
  --tmpfs /tmp:rw,uid=10001,gid=10001,size=1g,exec --pids-limit 512 --memory 3g --cpus 4 marshal-sandbox:latest >/dev/null
sleep 4
# Agent's src/ only; build config and contract from the orchestrator's copies.
docker exec "$ctr" sh -c 'cd /workspace && tar -cf - src' | docker exec -i "$h" tar -xf - -C /workspace
for d in "$root/app-scaffold" "$root/contract/spike/tests" "$root/contract/spike/holdout"; do
  tar -C "$d" --exclude=target --exclude=src/main -cf - . | docker exec -i "$h" tar -xf - -C /workspace; done
docker exec "$h" sh -c 'cd /workspace && mvn -B -o -q test > /tmp/h.log 2>&1; echo holdout_exit=$?; grep -hoE "(tests|failures|errors|skipped)=\"[0-9]+\"" target/surefire-reports/TEST-*holdout*.xml | tr "\n" " "; echo' | tee -a "$run/meta.txt"
docker rm -f "$h" >/dev/null
echo "sandbox kept: $ctr  run dir: $run"
