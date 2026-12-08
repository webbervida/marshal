#!/bin/sh
# Scripted stand-in for another team, for unattended trials: waits until <node> has started in <run>,
# then records the other team's change with `marshal external`. The run applies it at its next safe
# point (no implementation task writing) and re-plans on <ctx>. Every use is disclosed in BUILD-LOG.
# usage: inject-external.sh <run-id> <node> <patch> <actor> <ctx> <summary>
set -eu
[ $# -eq 6 ] || { echo "usage: $0 <run-id> <node> <patch> <actor> <ctx> <summary>" >&2; exit 2; }
root=$(cd "$(dirname "$0")/.." && pwd)
export MARSHAL_DB=${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal}
export MARSHAL_DB_USER=${MARSHAL_DB_USER:-marshal}
export MARSHAL_DB_PASSWORD=${MARSHAL_DB_PASSWORD:-marshal}
run=$1 node=$2 patch=$3 actor=$4 ctx=$5 summary=$6
while :; do
  n=$(PGPASSWORD=$MARSHAL_DB_PASSWORD psql -h localhost -p 55440 -U "$MARSHAL_DB_USER" "${MARSHAL_DB##*/}" -At -c \
      "select count(*) from events where run_id='$run' and node_id='$node' and type='engine.NodeStarted'")
  [ "$n" -gt 0 ] && break
  sleep 20
done
jar="$root/runs/$run/marshal.jar"
exec java -jar "$jar" external --run "$run" --ctx "$ctx" --patch "$patch" --actor "$actor" --summary "$summary"
