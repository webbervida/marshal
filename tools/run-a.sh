#!/bin/sh
# Scenario A, unattended (CI profile: scripted approver labelled NOT HUMAN; release non-releasable).
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
export MARSHAL_DB=${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal}
export MARSHAL_DB_USER=${MARSHAL_DB_USER:-marshal}
export MARSHAL_DB_PASSWORD=${MARSHAL_DB_PASSWORD:-marshal}
id=${1:-a-$(date -u +%Y%m%dT%H%M%SZ)}
# Run from a pinned copy so rebuilding the jar never disturbs a live run.
mkdir -p "$root/runs/$id"
[ -f "$root/runs/$id/marshal.jar" ] || cp "$("$root/tools/jar.sh")" "$root/runs/$id/marshal.jar"
exec "$root/tools/drive.sh" "$id" "$root/runs/$id/marshal.jar" --root "$root" \
  --ticket "$root/tickets/URL-101.yaml" --holdout "$root/contract/scenario-a/holdout" \
  --approvals "${APPROVALS:-CI_SCRIPTED}" --agent-timeout PT45M
