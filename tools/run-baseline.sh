#!/bin/sh
# Single-agent baseline: one implementer, raw ticket, the frozen contract of a Marshal run, same tools/sandbox/holdout.
# Default graph: one-shot, measured only. GRAPH=graph/baseline-reviewed.v1.yaml: the third arm (same review gate and
# rework budget as Marshal).
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
export MARSHAL_DB=${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal}
export MARSHAL_DB_USER=${MARSHAL_DB_USER:-marshal}
export MARSHAL_DB_PASSWORD=${MARSHAL_DB_PASSWORD:-marshal}
src=${1:?usage: run-baseline.sh <marshal-run-id> [baseline-run-id]   (GRAPH=graph/baseline-reviewed.v1.yaml for the third arm)}
id=${2:-baseline-$(date -u +%Y%m%dT%H%M%SZ)}
mkdir -p "$root/runs/$id"
[ -f "$root/runs/$id/marshal.jar" ] || cp "$("$root/tools/jar.sh")" "$root/runs/$id/marshal.jar"
exec java -jar "$root/runs/$id/marshal.jar" run --run-id "$id" --root "$root" --graph "${GRAPH:-graph/baseline.v1.yaml}" \
  --contract-from "$src" --ticket "$root/tickets/URL-101.yaml" --holdout "$root/contract/scenario-a/holdout" \
  --approvals CI_SCRIPTED --agent-timeout PT2H
