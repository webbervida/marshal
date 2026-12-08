#!/bin/sh
# Runs the four brownfield phases as one chain on one jar: each phase starts from the previous phase's
# frozen output (golden-v1 -> B1 -> B2 -> B3 -> B4). After each SUCCEEDED phase: anchor + verify, evidence,
# freeze the next base. Stops at the first phase that does not succeed (its run is left for a person).
# B3: the colleague's change is injected when I1 starts; the design is rejected once at H2 (scripted and
# labelled NOT HUMAN when unattended; by the person at the gate when APPROVALS=HUMAN).
# usage: [BASE=<golden.bundle>] run-chain.sh <label>   e.g. run-chain.sh c1 -> runs b1-c1, b2-c1, b3-c1, b4-c1
set -eu
label=${1:?usage: run-chain.sh <label>}
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
export MARSHAL_DB=${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal}
export MARSHAL_DB_USER=${MARSHAL_DB_USER:-marshal}
export MARSHAL_DB_PASSWORD=${MARSHAL_DB_PASSWORD:-marshal}
jar=$("$root/tools/jar.sh")
pinned="$root/runs/chain-$label.jar"
[ -f "$pinned" ] || cp "$jar" "$pinned"
reject="H2=Show in DESIGN.md that the migration is compatible with the previous app version (N-1), and how the campaign stats query uses an index instead of scanning click."

finish() { # <run-id> <next-base-out or ->
  run=$1
  status=$(java -jar "$pinned" status --run "$run" | head -1)
  echo "$status"
  case "$status" in *": SUCCEEDED"*) ;; *) echo "chain stopped at $run"; exit 1 ;; esac
  # The anchor tag is a witness, not an approval: signed with ANCHOR_KEY (default: the run's CI key) as ANCHOR_PRINCIPAL.
  keys="runs/$run/ci-keys"
  akey=${ANCHOR_KEY:-$keys/ci_ed25519} aprincipal=${ANCHOR_PRINCIPAL:-ci@marshal.invalid}
  mkdir -p "$keys"
  java -jar "$pinned" anchor --run "$run" --runs-dir runs --key "$akey" \
    --tsa http://timestamp.digicert.com --tsa-ca /etc/ssl/certs/ca-certificates.crt | tail -2
  echo "$aprincipal namespaces=\"git\" $(cut -d' ' -f1,2 "$akey.pub")" > "$keys/git_allowed_signers"
  java -jar "$pinned" verify --run "$run" --runs-dir runs --anchors \
    --git-allowed-signers "$keys/git_allowed_signers" --tsa-ca /etc/ssl/certs/ca-certificates.crt | tail -1
  java -jar "$pinned" evidence --graph graph/sdlc.v3.yaml --run "$run" --out "runs/$run/evidence.html" | tail -1
  [ "$2" = - ] || java -jar "$pinned" golden --from-run "$run" --runs-dir runs --out "$2" | tail -1
}

phase() { # <run-id> <base> <ticket> [extra options...]
  run=$1 base=$2 ticket=$3
  shift 3
  mkdir -p "runs/$run"
  [ -f "runs/$run/marshal.jar" ] || cp "$pinned" "runs/$run/marshal.jar"
  ./tools/run-b.sh "$base" "$ticket" "$run" "$@"
}

phase "b1-$label" "${BASE:-goldens/golden-v1.bundle}" tickets/URL-301.yaml
finish "b1-$label" "goldens/chain-$label-after-b1.bundle"
phase "b2-$label" "goldens/chain-$label-after-b1.bundle" tickets/URL-302.yaml
finish "b2-$label" "goldens/chain-$label-after-b2.bundle"
# The colleague change lands once the verifiers (T1) are running, so the re-plan visibly invalidates and re-runs
# work that already started, and reuses what it does not affect.
./tools/inject-external.sh "b3-$label" T1 brownfield/external/colleague-restore-click-index.patch \
  "colleague:data-team (fixture)" CTX:upstream "Restore click_code_time_idx for analytics reads (V5_1, CONCURRENTLY)" \
  > "runs/inject-b3-$label.out" 2>&1 &
# With a person at the gates (APPROVALS=HUMAN) the design review at H2 is theirs; unattended, it is scripted.
if [ "${APPROVALS:-CI_SCRIPTED}" = HUMAN ]; then
  phase "b3-$label" "goldens/chain-$label-after-b2.bundle" tickets/URL-303.yaml
else
  phase "b3-$label" "goldens/chain-$label-after-b2.bundle" tickets/URL-303.yaml --ci-reject "$reject"
fi
finish "b3-$label" "goldens/chain-$label-after-b3.bundle"
phase "b4-$label" "goldens/chain-$label-after-b3.bundle" tickets/URL-304.yaml
finish "b4-$label" "goldens/chain-$label-final.bundle"
echo "chain $label complete: goldens/chain-$label-final.bundle"
