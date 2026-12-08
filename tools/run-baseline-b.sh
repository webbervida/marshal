#!/bin/sh
# Single-agent baseline on a brownfield phase: one agent, the raw ticket, the same golden base, the frozen
# contract of a Marshal run of that phase, the same ticket constraints, tools, sandbox, holdout and gates.
# usage: run-baseline-b.sh <golden.bundle> <ticket.yaml> <marshal-run-id> <baseline-run-id>
# e.g.   run-baseline-b.sh goldens/chain-c1-after-b3.bundle tickets/URL-304.yaml b4-c1-r2 baseline-b4-1
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
export MARSHAL_DB=${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal}
export MARSHAL_DB_USER=${MARSHAL_DB_USER:-marshal}
export MARSHAL_DB_PASSWORD=${MARSHAL_DB_PASSWORD:-marshal}
base=${1:?usage: run-baseline-b.sh <golden.bundle> <ticket.yaml> <marshal-run-id> <baseline-run-id>}
ticket=${2:?ticket} src=${3:?marshal run} id=${4:?baseline run id}
mkdir -p "$root/runs/$id"
[ -f "$root/runs/$id/marshal.jar" ] || cp "$("$root/tools/jar.sh")" "$root/runs/$id/marshal.jar"
exec java -jar "$root/runs/$id/marshal.jar" run --run-id "$id" --root "$root" --graph graph/baseline.v2.yaml \
  --base "$base" --contract-from "$src" --ticket "$ticket" --holdout "$root/contract/scenario-a/holdout" \
  --approvals CI_SCRIPTED --agent-timeout PT2H
