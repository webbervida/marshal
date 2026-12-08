# Final engineering summary

## Plan and rationale

**Problem.** Coordinate AI agents through a full software delivery lifecycle so that the result is
trustworthy enough to merge: requirements that were understood, a design that fits the codebase, code that
passes tests it could not tamper with, documentation that matches the code, and a person accountable for
every risky step, with a record someone else can check.

**Approach.** Keep the decision-making deterministic and small, and let agents do only the work that
needs a model:

1. A static, versioned SDLC graph with six stages, gates and human checkpoints; a dynamic task graph that
   the planner proposes and the orchestrator validates and splices in.
2. A pure scheduler over an append-only, hash-chained event log: every transition is explainable, replay
   is exact, and a crash at any point resumes from the log (in-flight work is re-issued, so an effect can
   repeat; see LIMITATIONS).
3. Agents on headless Claude Code with one tool, the gateway: typed calls, role-scoped paths, content
   rules, execution in hardened disposable sandboxes, all logged.
4. Deterministic gates in clean sandboxes with orchestrator-owned configuration, a frozen black-box
   contract and hidden holdout tests; model review blocks only with a reproducing test.
5. Signed, digest-bound approvals for a closed list of high-impact actions; fail closed.

**Why not a framework.** Visibility and exact replay matter more than features at this size; ADR-001 maps
every concept onto Temporal for production.

## Artifacts

| Artifact | Where |
|---|---|
| Orchestrator (Java 21) | `orchestrator/` |
| SDLC graphs (versioned, hash-pinned) | `graph/` |
| Agent prompts (versioned, hash-pinned) | `prompts/` |
| Seeded scaffold and sandbox image | `app-scaffold/`, `sandbox/` |
| Tickets (Scenario A, B1–B4, C) and constraints | `tickets/` |
| Hidden holdout tests | `contract/scenario-a/holdout/` |
| SLOs, burn-rate alert rules, error-budget status | `slo/` |
| Brownfield org fixtures (CODEOWNERS, house rules, release calendar, other teams' tests) | `brownfield/org-fixtures/` |
| Architecture, ADRs, setup, testing, controls, limitations | `docs/`, `CONTROLS.md`, `LIMITATIONS.md` |
| The generated service as the agents left it after Scenarios A and B | `product/url-shortener/` (exported from `goldens/chain-c1-final.bundle`, which holds its 73 commits) |
| Per-run evidence (offline HTML), the final workspaces, cross-checks and an offline verification bundle | `evidence/` (working copies under `runs/<id>/`, not versioned) |
| Reliability metrics for all 28 recorded runs | `docs/METRICS.md`, `evidence/metrics-all-runs.json` |
| Prebuilt orchestrator jar for the offline demo and fault matrix | `dist/` |
| Demo recording (Scenario A, trial 4) | `recordings/scenario-a/` |

## What the runs showed, and the trade-off

- **Scenario A (greenfield)** and **Scenario B (four brownfield changes in a chain)** each completed all six
  stages, ending at a release candidate signed by the scripted approver (non-releasable). Three of the five
  tickets (the greenfield build, the brownfield enhancement, and the tests-and-docs change) were also given to
  a single agent with the same contract, sandbox, hidden holdout and gates.
- **The single agent passed nearly every gate at one third to one sixth of the cost.** What the graph added
  on the two code changes was defects that no gate could see, proven by the review with a failing test and
  then fixed (three of them are present in the single agent's greenfield code, one in its brownfield
  enhancement); on the tests-and-docs change, a ticket threshold met instead of missed by 0.1 point; and each
  time the spec, design, approvals and the record. The trade-off is stated as it was measured: the orchestration buys
  governance and defect discovery, not capability, and costs three to six times as much. Where a change is
  low-risk, a single agent behind the same gateway and gates is the better choice, and the platform supports
  that (it is how the baseline ran).
- **Scenario C (ambiguous)** is recorded both ways. Unanswered, the run refuses to guess, waits durably and
  stops safely at the deadline. Answered (`c-1`), a person scoped the ticket, rejected the first design,
  amended a frozen contract twice, decided three escalations and signed the release: 598 tests, the hidden
  holdout 12 of 12, mutation 94%, two privacy defects proven by the reviewer and fixed, $10.59. It also
  exposed two orchestrator defects, both disclosed: build errors past the first 256 KB of output never reach
  the agents (LIMITATIONS 25), and a rejection that adds a requirement is routed to the architect, who cannot
  edit the spec (LIMITATIONS 23).
- **Who signed:** in `c-1`, a person, at every gate. In Scenarios A and B, the scripted approver, labelled as
  such and non-releasable.
- One run per arm throughout. All 28 runs, including the ones that failed, are in `docs/METRICS.md`; what they
  found is summarised at the top of `BUILD-LOG.md`.

## Risks, failure scenarios and validation

| Risk | Effect if unmitigated | Control | Shown by | Residual |
|---|---|---|---|---|
| Agent edits or disables the tests that judge it | False green | Contract and test config unwritable (SEC-03); contract hashed into a lock; owned config restored at the gate; executed-test manifest; zero skips | `PathPolicyTest`; `gate.acceptance` events | An agent can still write weak *new* tests; the hidden holdout and mutation score bound this |
| Agent special-cases visible test inputs | Passes tests, fails users | Hidden holdout with different inputs; disclosure field in `finish` | Holdout results in `evidence.html` | Holdout coverage is finite |
| Prompt injection via repo content or tool output | Agent steered off-task | Data tagged as untrusted; no network, no credentials, typed tools, role-scoped paths | `CONTROLS.md` #1–4 | Contained, not prevented |
| Agent reaches outside its sandbox | Host or data compromise | Container with no network, read-only root, no capabilities, non-root; no docker socket; paths resolved inside the sandbox and refused if they pass through a symlink | Sandbox verification; `PathPolicyTest`; `SymlinkEscapeTest` | Container is not a VM boundary |
| Partial work from a failed attempt corrupts the codebase | Broken main | Attempts in disposable sandboxes; orchestrator applies a filtered patch only after checks | ADR-003; chaos "crash after side effect" | None found |
| Orchestrator crashes mid-run | Lost or duplicated work | State is a fold of the log; idempotency keys; durable checkpoints (git bundle) | `OrchestratorTest`; chaos "crash before/after" | Unanchored log tail can be rewritten by its owner |
| Model provider outage | Stuck or thrashing run | Backoff with full jitter; breaker; safe stop; resume | Chaos "provider outage" | None |
| Runaway cost | Budget overrun | Token, $, time and retry budgets; safe stop | `SchedulerTest` budget case | List-price accounting only |
| Approval forged, replayed or reused after a change | Unreviewed change ships | ssh signature over digests, policy hash, graph hash, nonce; void on change; trust set with roles | Approvals tests; `RecordReplayTest` | One person holds every role here |
| Log rewritten after the fact | Evidence cannot be trusted | Hash chain; database append-only; external anchors (signed tag, RFC 3161) | Anchor tests: full rewrite caught | Up to the last anchor |
| Spec ambiguity resolved by guessing | Wrong product | Ambiguity gate; questions only where an answer changes a check; durable wait; labelled defaults when unattended | Scenario C; `R2` gate | Question quality depends on the model |
| Another team changes the base mid-run | Stale or conflicting release | External changes applied at safe points; REQ/context-level re-plan; verifiers re-run | Chaos "main moves during fan-out" | Conflicts escalate to a person |
| Brownfield change breaks consumers or rollback | Outage | Ticket constraints (API policy, frozen tests/paths), migration lint, N-1 schema check, consumer contracts, CODEOWNERS | `TicketConstraintsTest`, `ReleaseChecksTest` | Structural OpenAPI diff, not a full one |
| Non-determinism in hashing or replay | Approvals or resume break across processes | Canonical JSON; sorted sets; graph and prompt files pinned by hash | `GraphHashStabilityTest` (fresh JVM), immutability tests | None known |

## Assumptions

- The reviewer may have no Docker, no network and no model access; every claim has an offline form
  (the reports under `evidence/`, `make demo`, `make chaos`) and the live path is optional.
- Model vendors may receive workspace contents; the code in this repository may leave the firm.
- Production would run on the firm's workflow engine, model gateway, identity provider and ticketing.
- Approvers are registered principals with roles; in this project one person holds them all.

## Limitations

See [LIMITATIONS.md](LIMITATIONS.md) (three buckets: out of scope by choice, accepted, addressed by
design). What was considered and deferred for time, with where each next step is written, is in the README
("Scope: what I considered and deferred").
