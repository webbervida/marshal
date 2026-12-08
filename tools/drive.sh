#!/bin/sh
# Drives one run to its end, with a person at the gates. Runs it; when it stops to wait for a person, prints
# what is waiting (the ticket's last comment names the packet and the exact command) and blocks in
# `marshal await` until a decision is recorded or the wait times out; then continues the same run from its log.
# usage: drive.sh <run-id> <jar> <marshal run options except --run-id...>
set -u
root=$(cd "$(dirname "$0")/.." && pwd)
id=$1 jar=$2
shift 2
while :; do
  java -jar "$jar" run --run-id "$id" "$@" | tail -25
  st=$(java -jar "$jar" status --run "$id" | head -1)
  case "$st" in
    *": AWAITING_HUMAN"* | *": NEEDS_HUMAN"*) ;;
    *) echo "$st"; exit 0 ;;
  esac
  echo
  echo "== $id is waiting for a person =="
  # The latest comment that asks a person for something: an approval, or an escalation decision.
  python3 "$root/tools/board-latest.py" "$root/runs/$id" 'then sign: marshal approve' 'ESCALATED '
  echo "   approve: tools/sign.sh $id    reject: tools/sign.sh $id --reject \"reason\""
  echo "   escalation: java -jar $jar resolve --run $id --node <node> --retry --note \"...\" --key \"\$MARSHAL_KEY\"  (or --stop)"
  java -jar "$jar" await --run "$id" --timeout "${AWAIT_TIMEOUT:-PT2H}"
done
