#!/bin/sh
# Signs the approval a run is waiting for, as a person, with the key in MARSHAL_KEY. Shows the review packet
# first. The command comes from Marshal's own ticket comment (never an agent's), so the request id and the hashes
# are the run's.
# usage: sign.sh <run-id>                      approve
#        sign.sh <run-id> --reject "<reason>"  reject (the reason is signed and goes back to the agent)
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
id=$1
: "${MARSHAL_KEY:?set MARSHAL_KEY to your signing key}"
: "${MARSHAL_ALLOWED_SIGNERS:?}" "${MARSHAL_ROLES:?}"
cmd=$(python3 "$root/tools/board-latest.py" "$root/runs/$id" 'then sign: marshal approve' | sed -n 's/.*then sign: //p')
[ -n "$cmd" ] || { echo "no pending approval in runs/$id"; exit 1; }
packet=$(printf '%s\n' "$cmd" | sed -n 's/.*--workspace \([^ ]*\).*/\1/p')
echo "Review packet: $packet"
find "$packet" -type f | sort | sed 's/^/  /'
printf 'Signed as the principal registered for %s. Continue? [y/N] ' "$MARSHAL_KEY"
read -r ok
[ "$ok" = y ] || { echo "not signed"; exit 1; }
args=$(printf '%s\n' "$cmd" | sed "s|^marshal approve ||; s|<your key>|$MARSHAL_KEY|")
if [ "${2:-}" = --reject ]; then
  # shellcheck disable=SC2086
  java -jar "$root/runs/$id/marshal.jar" reject $args --reason "${3:?reason}"
else
  # shellcheck disable=SC2086
  java -jar "$root/runs/$id/marshal.jar" approve $args
fi
