#!/bin/sh
# Scenario C (ambiguous) on a golden base. The hidden holdout is the base behaviour (A holdout as regression): an
# ambiguous ticket has no routes to test blind. Unattended trials use the labelled answers fixture;
# NO_ANSWERS=1 runs without it (the Definition of Ready path: wait, then a safe stop at the deadline).
# usage: run-c.sh <golden.bundle> [run-id] [extra run options, e.g. --approval-ttl PT10M]
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
export MARSHAL_DB=${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal}
export MARSHAL_DB_USER=${MARSHAL_DB_USER:-marshal}
export MARSHAL_DB_PASSWORD=${MARSHAL_DB_PASSWORD:-marshal}
base=${1:?usage: run-c.sh <golden.bundle> [run-id] [extra run options...]}
id=${2:-c-$(date -u +%Y%m%dT%H%M%SZ)}
if [ $# -ge 2 ]; then shift 2; else shift $#; fi
mkdir -p "$root/runs/$id"
[ -f "$root/runs/$id/marshal.jar" ] || cp "$("$root/tools/jar.sh")" "$root/runs/$id/marshal.jar"
[ "${APPROVALS:-}" = HUMAN ] || echo "run-c: APPROVALS is not HUMAN, so the scripted CI approver (NOT HUMAN) signs and, unless NO_ANSWERS=1, the labelled answers fixture is used. For a person at the gates: APPROVALS=HUMAN." >&2
[ "${NO_ANSWERS:-0}" = 1 ] || [ "${APPROVALS:-}" = HUMAN ] || [ -f "$root/runs/$id/answers.yaml" ] || cp "$root/tickets/URL-201.answers.fixture.yaml" "$root/runs/$id/answers.yaml"
exec "$root/tools/drive.sh" "$id" "$root/runs/$id/marshal.jar" --root "$root" --base "$base" \
  --ticket "$root/tickets/URL-201.yaml" --holdout "$root/contract/scenario-a/holdout" \
  --approvals "${APPROVALS:-CI_SCRIPTED}" --agent-timeout PT45M "$@"
