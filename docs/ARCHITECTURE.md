# Architecture

Marshal is a small, deterministic orchestrator that runs coding agents under supervision and records
everything it does in a form someone else can check. Agents write code and documents; the orchestrator
decides what runs next; deterministic gates decide what is good enough; a human signs anything risky.

```
            ticket (YAML, Jira-shaped)
                    |
   +----------------v-----------------+        +-----------------------------+
   |  Orchestrator (event loop)       |<------>|  Event log (Postgres)       |
   |  Scheduler.step(state, event)    |        |  append-only, hash-chained, |
   |    -> (state', commands)  PURE   |        |  content-addressed blobs,   |
   +----------------+-----------------+        |  external anchors           |
                    | commands                 +-----------------------------+
        +-----------+------------+-------------------+
        v                        v                   v
  Agent attempts           Gates (deterministic)   Human gates
  headless Claude Code     fresh sandbox, owned    ssh-signed, digest-bound
  + Gateway (only tool)    config, holdout tests   approvals; durable waits
  in a disposable sandbox
        |
        v  patch (filtered to the role's paths)
  Main workspace (single writer = the orchestrator), exported as a git bundle after every commit
```

## Components

One Maven module (`orchestrator/`), plain Java 21 with picocli, Jackson and JDBC. No Spring, no DI
framework. Package boundaries are enforced by ArchUnit (`src/test/java/dev/marshal/arch`).

| Package | Responsibility |
|---|---|
| `graph` | SDLC graph model and validator (acyclic, every stage present, rework edges point upstream), task splicing |
| `engine` | The scheduler: a pure step function over sealed event and command types; node state machine; fallback chain; budgets; circuit breaker; retry backoff |
| `run` | The event loop (`Orchestrator`), live executor, gates, workspace, approval desk, ticket board |
| `store` | Append-only Postgres event log with a per-run hash chain and content-addressed blobs; in-memory twin for tests |
| `gateway` | The only path from an agent to the world: typed tools, path and content policy, stdio MCP server |
| `sandbox` | Hardened container lifecycle (`docker exec`), binary-safe exec, git-bundle checkpoints |
| `agents` | Runs one agent attempt on headless Claude Code with the gateway as its only tool |
| `approvals` | Signed, digest-bound approvals (ssh signatures), trust set, profiles, scripted CI approver |
| `anchor` | External anchors for the chain: ssh-signed git tags and RFC 3161 timestamps; offline verification bundle |
| `metrics`, `evidence` | Metrics computed only from the log; the self-contained `evidence.html` |
| `demo`, `chaos` | Replay of recorded runs (`make demo`); the fault matrix (`make chaos`) |

## Orchestration model

**Two graphs.** The SDLC graph (`graph/sdlc.v3.yaml`) is static and versioned: six top-level stages
(requirements, architecture/design, implementation, testing, documentation, release readiness) with
gates and human approvals. The task graph is dynamic: the planner agent proposes `plan/tasks.yaml`, the
orchestrator validates it (DAG, single sink, ids, REQ coverage) and splices it into the implementation
stage. Agents propose; only the orchestrator changes the graph.

**Parallelism with synchronization, in three places.**
1. Documentation drafting (W1) starts when requirements pass and runs alongside design, contract and
   implementation; finalization (W2) waits for the testing join.
2. The testing fan-out runs four verifiers (acceptance + holdout, security, review, quality) joined
   with ALL_SUCCEED; a failing branch cancels its running siblings.
3. Contract authoring (T0) and decomposition (D2) run in parallel after design and synchronize at one
   human gate (H2) that approves spec, contract and plan together.

**Non-linear paths.** Clarification (the requirements gate asks only questions whose answers would
change an acceptance check), bounded rework loops (a failing gate sends the implementation back with
structured feedback, up to `maxRework`, then escalates), design rejection by a human (re-runs design
and everything downstream, reuses what is outside that region), and the runtime splice of tasks.
Loops are expressed as bounded rework edges, never as cycles, so the graph stays a DAG.

**The scheduler is a pure function.** `Scheduler.step(state, event)` returns the next state and a list
of commands. No clock, no I/O, no randomness: retry jitter is derived from a hash of the command's
idempotency key. The run state is always a fold of the event log; the live loop folds strictly in log
order, including events other processes append (approvals, stop requests), so live state equals a
replay. After a crash, the loop rebuilds state from the log and re-issues only in-flight work; each
command carries an idempotency key (`run:node:attempt:step`). The live executor does not keep a ledger of
effects it has already applied, so delivery is at-least-once: an agent attempt or a commit that finished just
before a crash can run again (see LIMITATIONS). Only one orchestrator process may drive a run: it holds a
database lease on the run id for its lifetime, and a second process is refused.

**Node lifecycle.** `PENDING → RUNNING → SUCCEEDED`, plus `RETRY_WAIT`, `AWAITING_APPROVAL`,
`COMPENSATING`, `SKIPPED`, `ESCALATED`, `CANCELLED`, `FAILED`, `STOPPED_SAFE`. Transitions are a table;
an illegal transition throws. Rework and re-plan create a new node version; late results from a
superseded attempt are recognised as stale and ignored.

```mermaid
stateDiagram-v2
  [*] --> PENDING
  PENDING --> RUNNING
  PENDING --> AWAITING_APPROVAL: human node
  PENDING --> SKIPPED: nothing to ask
  RUNNING --> SUCCEEDED
  RUNNING --> COMPENSATING: attempt failed
  RUNNING --> CANCELLED: sibling failed or stop
  COMPENSATING --> RETRY_WAIT: sandbox discarded
  COMPENSATING --> ESCALATED: fallback chain used up
  RETRY_WAIT --> RUNNING: backoff elapsed
  AWAITING_APPROVAL --> SUCCEEDED: signed approval
  AWAITING_APPROVAL --> FAILED: signed rejection
  AWAITING_APPROVAL --> STOPPED_SAFE: deadline passed
  ESCALATED --> PENDING: person grants a retry
  ESCALATED --> STOPPED_SAFE: person stops the run
  SUCCEEDED --> PENDING: rework or re-plan (new version)
  FAILED --> PENDING: rework (new version)
  STOPPED_SAFE --> PENDING: resume
```

The diagram shows the main paths; the full table is `engine/NodeStatus.java`.

## The record

Everything the scheduler decided and everything that happened is one row in an append-only log. A run's
state is never stored: it is recomputed by folding these rows in order.

| Field | Meaning |
|---|---|
| `run_id`, `seq` | The run and the event's position in it. Appends are serialized per run by a row lock on the run's head. |
| `at` | When it was recorded (never read by the scheduler). |
| `node_id`, `attempt` | Which node and attempt it concerns, when it concerns one. |
| `actor` | Who acted: `orchestrator`, `executor`, `agent:<role>`, `gate`, `gateway`, `ci:<principal>`, `human:<principal>`, or an external party such as `colleague:<team>`. |
| `type` | `engine.*` are the scheduler's inputs (`NodeSucceeded`, `ApprovalGranted`, `Replanned`...); `cmd.*` are its outputs (`StartNode`, `RequestApproval`...); `gateway.call` is one tool call with its policy verdict; `gate.*` is a gate result; `approval.*` is the approval lifecycle; `agent.attempt` carries model, prompt hash and runtime version. |
| `payload`, `payload_hash` | The event body as canonical JSON, and its SHA-256. Large bodies (patches, prompts) are stored once, by content hash. |
| `model_id`, `prompt_hash` | Set on events produced by a model call. |
| `provenance` | `live`, or `replay` when the event was re-emitted while replaying a recording. |
| `prev_hash`, `hash` | The chain: each event's hash covers its content and the previous event's hash. |

The database refuses updates and deletes (a trigger). In this demo the application connects as the
database's owner, which could disable the trigger; production would use a role that can only insert and
read. `marshal verify` recomputes the chain; `--anchors` also checks the head against witnesses (an
ssh-signed git tag and an RFC 3161 timestamp from a public authority), which is what catches a complete
rewrite by the database's owner. The git tags are kept in a local repository by default, and the timestamp
token, issued by a public authority, is stored locally too (LIMITATIONS 5). `verify --anchors` fails when no anchor is authenticated.

## Re-planning, with a recorded example

Each node declares what its output depends on: requirement ids, the whole spec (`*`), or an organisational
input such as the house rules or the upstream main branch (`CTX:*`). When one of those changes, the
scheduler invalidates exactly the nodes that declare it and everything downstream of them, gives each a
new version, and reuses the rest. Work that was already approved keeps its approval only if the digests the
signature covers are unchanged.

From run `b3-c1` ([report](https://webbervida.github.io/marshal/evidence/scenario-b/b3-c1.html)):

| seq | Event | What it records |
|---|---|---|
| 351 | `external.change.requested` | A colleague's migration (`V5_1`, restoring an index) is merged upstream while task I1 is writing. Recorded, not yet applied. |
| 446 | `external.change.applied` | I1 has finished, so no agent is writing. The orchestrator applies the change to the main workspace and records the paths it touched; those paths are now denied to agents for the rest of the run. |
| 448 | `engine.Replanned` | Cause: `CTX:upstream` changed. Reused: R1, R2, H1, R3, D1, D2, T0, H2, W1 and I1, with their approvals. Invalidated: none, because every node that declares `CTX:upstream` (the four verifiers, the join, final docs, release readiness) had not run yet and simply runs on the merged code. |

The same mechanism handles a rejection at the design gate (the design and everything downstream get a new
version; requirements and the documentation draft are reused). `b3-c1` contains one, at seq 210, made by the
scripted approver.

## Concurrency and scale

- **Within a run** nodes run on virtual threads, as many at once as the graph allows (four in the recorded
  runs). Agents never write concurrently to shared state: each attempt works in its own sandbox, and the
  orchestrator is the only writer to the main workspace, applying one accepted patch at a time.
- **Across runs** each run has its own log chain and its own workspace, so runs do not contend. Several
  ran side by side during development.
- **What limits it** is one orchestrator process per run and one Docker host. Because all state is in the
  log and the scheduler is a pure function of it, moving to several hosts is a change of executor, not of
  model: this is the point at which ADR-001 says to adopt a workflow engine. The single integration point per
  repository would then need a queue; that is not built.

## Control flow of one agent attempt

1. The orchestrator clones the main workspace into a fresh attempt sandbox (no network, read-only
   root, all capabilities dropped, non-root, tmpfs workspace and Postgres data, pid/memory/cpu limits).
2. It starts headless Claude Code with every built-in tool disabled, only the Marshal gateway as an
   MCP server, user settings and hooks excluded, our own system prompt, and a pinned model per role.
   The session's init event lists the tools it actually received; anything other than the role's
   gateway tools fails the attempt (policy).
3. Every tool call goes through the gateway: typed arguments, path policy (role allow-list, denied
   build/verification/contract paths, no symlinks), content policy (no bidi/zero-width characters, no
   secret-shaped strings), execution in the sandbox with a fixed argv, and a journal entry.
4. Build and test output is parsed into a short structured digest (`file:line`, rule or test,
   message); raw logs are kept beside the run, never shown to the model.
5. When the agent calls `finish`, the orchestrator checks required outputs and, for implementation
   tasks, that the task's tests are green. Then it takes the attempt's patch, keeps only paths the
   role may write, applies it to the main workspace and commits. The attempt sandbox is discarded.

Compensation (undoing a failed step, as in the saga pattern) is therefore cheap and exact: a failed or cancelled attempt never touched the main
workspace, so compensating it means discarding its sandbox.

## Failure handling

| Failure | Handling |
|---|---|
| Transient (provider overload, sandbox hiccup) | Capped exponential backoff with full jitter; per-dependency circuit breaker (3 consecutive) opens → safe stop |
| Permanent (tests red, invalid output) | Fallback chain: retry with feedback → fresh context at higher effort or next tier → escalate to a human |
| Stalled (same failure twice) | Skip straight to the higher-effort step |
| Policy (denied action blocks progress) | Escalate to a human |
| Agent blocked twice (it reports it cannot proceed, on consecutive attempts) | Escalate to a human at once; the first report is retried |
| A gate cannot run (its build hit the time limit, infrastructure) | Retry the gate, never rework the code; then escalate as "gate could not run" |
| Budget (tokens, $, agent time, retries) | Safe stop |
| Compensation fails | `NEEDS_HUMAN`, nothing else runs |
| Approval timeout | Safe stop (fail closed); the run never guesses |

**Operator commands are signed too.** Stop, resume and resolving an escalation change a run's course, so,
like approvals, they need a registered key. The CLI signs a statement (run, command, node, decision, note,
time) in its own signature namespace, checks it against the trust set, records it as `operator.command`,
and attributes the resulting engine event to the actor the key's role implies: `human:<principal>` for a
person's key, `ci:<principal>` for the scripted key. The operating-system user is never recorded.

**A person at the gates.** `marshal run` returns when the run is waiting for a person.
`tools/drive.sh` runs it, prints what is waiting, blocks in `marshal await` until a decision is recorded,
and continues; `tools/sign.sh` shows the review packet and signs the pending approval with the person's
key.

A safe stop cancels running attempts, compensates them, and leaves a resumable `STOPPED_SAFE` run.

## Verification

- The acceptance contract is black-box HTTP only. It must compile and must fail on the bare scaffold
  before it can be frozen; its files and test names are hashed into `contract.lock.json`.
- The acceptance gate runs in a fresh sandbox with orchestrator-owned build and test configuration
  restored, re-hashes the contract against the lock, adds hidden holdout tests, and checks the executed
  test manifest (every locked test ran, zero skipped). Holdout failures are reported by ticket
  criterion and count, never by input.
- Review findings block only when they are high impact (a broken requirement, a security issue, data loss, a
  wrong answer when a dependency fails) and come with a reproducing test that fails now; otherwise they are
  advisory. Review is budgeted: a fresh reviewer finds new edge cases every round, so proven findings block
  only in the first two rounds. One proven later becomes a follow-up ticket and is listed in the change
  record, where the release approver sees it.
- At release readiness the orchestrator archives the change's design as `docs/design/history/<ticket>.md`
  (agents cannot write there), because the next change's architect rewrites `docs/design/DESIGN.md`.

## Key decisions

See `docs/adr/`. In short: a hand-rolled engine so every transition is visible (production would use
Temporal or the firm's engine; ADR-001 maps the concepts), REQ-level re-planning, a single writer with
parallel readers and verifiers, risk-tiered signed approvals, a seeded scaffold with a black-box
contract, the stack choices for the generated service, and the agent runtime locked down to one tool (ADR-007).
