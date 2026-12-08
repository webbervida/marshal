# Setup

Three ways in, from least to most demanding. Each stands on its own.

## 1. Read only (no installs)

Open any report under `evidence/` in a browser (each is one self-contained file and works offline), browse
the generated service under `product/url-shortener/`, or read `FINAL-ENGINEERING-SUMMARY.md`,
`docs/ARCHITECTURE.md` and the ADRs.

## 2. The demo and the fault matrix (Java 21 and ssh-keygen)

`./demo` (Windows: `.\demo.cmd` in PowerShell or Command Prompt) checks the machine and picks a way to run: an installed Java 21, a portable
Java 21 downloaded into `.marshal-jdk/` (asks first; checksum verified), or Docker. `./demo doctor` only
reports what it finds. The commands below are what it runs.

```sh
make demo                       # or: java -jar dist/marshal.jar demo --recording recordings/scenario-a
make chaos                      # eight injected faults against the real orchestrator, in memory
```

A prebuilt jar ships in `dist/` (its SHA-256 is beside it), so neither command needs a build, Docker, a
database or a network. A jar you build yourself (see 3) takes precedence. The demo keeps its event log in
memory and prints the path of an event listing at the end.

## 3. Live runs (Docker, JDK 21 or Docker for the build, Claude Code, model access)

| Requirement | Why |
|---|---|
| Docker | sandboxes for agents and gates; the event-log Postgres |
| JDK 21 + Maven 3.9, or Docker | building the orchestrator (`tools/mvn` builds inside a pinned `maven:3.9-eclipse-temurin-21` image) |
| Claude Code CLI, logged in | agent runtime (`claude -p`, non-interactive mode); models are pinned per role in `run/LiveExecutor.java` |
| `ssh-keygen`, `git`, `openssl` | approvals (signatures), anchors |

```sh
make build              # orchestrator jar
make sandbox            # hardened sandbox image; warms the offline Maven repository with a real build
make db                 # Postgres for the event log on 127.0.0.1:55440
make test               # all orchestrator tests
make run-a              # Scenario A, unattended (scripted CI approver, labelled NOT HUMAN)
make status RUN=<id>    # state rebuilt from the log; chain verification
make evidence RUN=<id>  # runs/<id>/evidence.html
make metrics RUN=<id>   # reliability, latency, governance and cost metrics from the log
make lineage RUN=<id> REQ=REQ-001   # one requirement traced to tasks, commits, tests, gates, approvals
```

### The scenarios

All of these need `make build`, `make sandbox` and `make db` first (the scripts pin a copy of the locally
built jar beside each run). Run ids are yours to choose. Unless stated, approvals come from the scripted CI
approver, which is labelled NOT HUMAN and whose approvals are recorded as not releasable.

```sh
# A. Greenfield (URL-101)
tools/run-a.sh a-1

# B. The four brownfield tickets as one chain, each on the previous one's frozen output.
#    Starts from goldens/golden-v1.bundle; B3 gets a scripted design rejection and a colleague's change.
tools/run-chain.sh c2                      # runs b1-c2, b2-c2, b3-c2, b4-c2
#    One phase alone:
tools/run-b.sh goldens/golden-v1.bundle tickets/URL-301.yaml b1-x

# C. Ambiguous (URL-201), answered by a person (how c-1 was recorded; see "Approving as a person" below):
APPROVALS=HUMAN tools/run-c.sh goldens/after-b2.bundle c-x --approval-ttl PT3H
#    Nobody answers, so the run waits and then stops safely:
NO_ANSWERS=1 tools/run-c.sh goldens/after-b2.bundle c-x --approval-ttl PT10M

# Single-agent baselines: reuse the frozen contract of a finished graph run.
tools/run-baseline.sh a-1 baseline-x                                                  # greenfield
tools/run-baseline-b.sh goldens/chain-c1-after-b3.bundle tickets/URL-304.yaml b4-c1-r2 baseline-b4-x
```

With `APPROVALS=HUMAN` the same scripts put a person at every gate: `run-a.sh`, `run-b.sh`, `run-c.sh` and
`run-chain.sh` go through `tools/drive.sh`, which runs until the run waits for a person, prints what is
waiting, blocks until a decision is recorded, and continues. In the chain, the B3 design review is then the
person's, not scripted. In Scenario C the person writes `runs/<id>/answers.yaml` before signing H1.

### Approving as a person (one-time setup)

```sh
mkdir -p ~/.config/marshal
ssh-keygen -t ed25519 -f ~/.config/marshal/approver_ed25519 -C you@example.com   # set a passphrase
echo "you@example.com namespaces=\"marshal-approval,marshal-operator\" $(cut -d' ' -f1,2 ~/.config/marshal/approver_ed25519.pub)" \
  > ~/.config/marshal/allowed_signers
echo '{"you@example.com":"HUMAN"}' > ~/.config/marshal/roles.json
export MARSHAL_ALLOWED_SIGNERS=~/.config/marshal/allowed_signers MARSHAL_ROLES=~/.config/marshal/roles.json
export MARSHAL_KEY=~/.config/marshal/approver_ed25519.pub   # the .pub: signing goes through ssh-agent
eval "$(ssh-agent)" && ssh-add ~/.config/marshal/approver_ed25519   # once per terminal; asks for the passphrase
```

The passphrase is what keeps the key a person's: an agent on the same machine cannot type it. Marshal calls
`ssh-keygen` without a terminal, so it cannot ask for the passphrase itself: the key has to be loaded into
ssh-agent first, in the terminal you sign from (otherwise signing fails with an `ssh_askpass` error).

- **Approve or reject what a run is waiting for:** `tools/sign.sh <id>` or
  `tools/sign.sh <id> --reject "reason"`. It lists the review packet, asks for confirmation, and signs the
  pending request (the run's ticket comment holds the exact request id and hashes).
- **Decide an escalation:** `marshal resolve --run <id> --node <node> --retry --note "guidance" --key "$MARSHAL_KEY"`
  (or `--stop`).
- **Stop or resume a run:** `marshal stop --run <id> --key "$MARSHAL_KEY"`, `marshal resume ...`. Operator
  commands are signed like approvals and recorded under the key's principal.

### Anchoring

`marshal anchor --run <id>` writes an ssh-signed git tag and requests an RFC 3161 timestamp for the log
head (only the hash leaves the machine). Runs never wait for anchoring; `marshal verify --run <id>
--anchors` reports any mismatch and how many events follow the last anchor.

### Troubleshooting

- *The host has a Java 21 runtime but no compiler:* use `tools/mvn` (Docker) to build.
- *An older java comes first on PATH:* the `make` targets find a Java 21 by themselves (`tools/java-path.sh`:
  JAVA_HOME, PATH, /usr/lib/jvm, macOS, SDKMAN) and say plainly if there is none. Scripts under `tools/` use
  the java on PATH, so put a Java 21 first there.
- *Signing fails with `ssh_askpass` or "incorrect passphrase":* the key is not loaded in ssh-agent in this
  terminal, or `MARSHAL_KEY` names the private key instead of the `.pub` (see "Approving as a person").
- *A live run should have a person at the gates:* set `APPROVALS=HUMAN`. Without it the scripted CI approver
  (labelled NOT HUMAN) signs, and Scenario C uses the labelled answers fixture.
- *A run stopped safely:* `make status RUN=<id>` shows why; `marshal resume --run <id> --key ...` then the
  same `run` command continues it.
- *Leftover containers after an interrupted run:* `make clean-sandboxes`.
