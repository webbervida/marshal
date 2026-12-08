#!/bin/sh
# Scenario B phase on a golden base: tools/run-b.sh <golden.bundle> <ticket.yaml> [run-id] [extra run options...]
# e.g. B3 unattended: tools/run-b.sh <base> tickets/URL-303.yaml b3-1 --ci-reject "H2=<reason>"
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
export MARSHAL_DB=${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal}
export MARSHAL_DB_USER=${MARSHAL_DB_USER:-marshal}
export MARSHAL_DB_PASSWORD=${MARSHAL_DB_PASSWORD:-marshal}
base=${1:?usage: run-b.sh <golden.bundle> <ticket.yaml> [run-id]}
ticket=${2:?ticket}
id=${3:-b-$(basename "$ticket" .yaml)-$(date -u +%Y%m%dT%H%M%SZ)}
if [ $# -ge 3 ]; then shift 3; else shift $#; fi
mkdir -p "$root/runs/$id"
[ -f "$root/runs/$id/marshal.jar" ] || cp "$("$root/tools/jar.sh")" "$root/runs/$id/marshal.jar"
exec "$root/tools/drive.sh" "$id" "$root/runs/$id/marshal.jar" --root "$root" --base "$base" \
  --ticket "$ticket" --holdout "$root/contract/scenario-a/holdout" --approvals "${APPROVALS:-CI_SCRIPTED}" --agent-timeout PT45M "$@"
