# Marshal

**A small, deterministic orchestrator that runs coding agents through a full software delivery lifecycle
under supervision, and records everything it does in a form someone else can check.** Agents write the code
and documents; the orchestrator decides what runs next; deterministic gates decide what is good enough; a
person signs anything risky. The demonstration product is a URL shortener with analytics (Spring Boot 4.1,
Java 21, Postgres), built and then changed four times by the agents.

## Start here

Every row works on its own; nothing needs to be installed for the first four.

| If you have | Do this | You will see |
|---|---|---|
| 1 minute | Look at the picture below | One recorded run from ticket to signed release: requirements, design, five implementation tasks, parallel verifiers, a reviewer sending work back four times, documentation, release |
| A browser | Open [the greenfield run's report](https://webbervida.github.io/marshal/evidence/scenario-a/marshal-a-trial-4.html) (or [the report index](https://webbervida.github.io/marshal/evidence/)) | Every attempt, approval, gate result and policy denial, the metrics with their definitions, and the raw log. Each report is one offline HTML file; GitHub shows `.html` files as source, so use these links or download the file |
| 2 minutes | Open [the run a person signed](https://webbervida.github.io/marshal/evidence/scenario-c/c-1.html) (Scenario C) | A one-sentence ticket the system refused to guess at; a person answering its questions, rejecting the first design, amending a frozen test twice, deciding escalations and signing the release, every decision with their own key |
| 5 minutes | Browse [`product/url-shortener/`](product/README.md) | What the agents produced: the service, its OpenAPI document, 16 ADRs, its tests and its own README |
| A GitHub account | [Open in GitHub Codespaces](https://codespaces.new/webbervida/marshal), then type `./demo` | The demo below, in a browser tab, with nothing installed locally |
| A terminal, on any machine | `./demo` (Windows: `.\demo.cmd` in PowerShell or Command Prompt) from the cloned folder | The launcher checks the machine first and says what it found. It uses an installed Java 21, or offers a portable one (downloaded into the folder, checksum verified, no admin rights), or Docker; if nothing can run, it says so and points to the browser options above. The demo is a recorded run replayed through the live scheduler: it stops at each human gate for **you** to approve or reject, and your signature is real |
| The same | `./demo chaos` (or `make chaos`) | Eight injected faults (crashes, a failing parallel branch, an approval timeout, a provider outage, the main branch moving) against the real orchestrator |
| Docker and model access | [docs/SETUP.md](docs/SETUP.md) | Live runs: agents on headless Claude Code, gates in hardened containers |

![Timeline of the recorded greenfield run: each SDLC stage as a lane, parallel verifiers, four review rounds, signed gates](docs/img/a-timeline.png)

**Cost to you: nothing.** The demo and the fault matrix use no AI and no model access: they replay recorded runs
through the prebuilt jar in `dist/`, with no database and no network. Only live runs call models, through
the Claude Code account logged in on your machine (the recorded runs cost $2 to $27 each at list price; see [METRICS](docs/METRICS.md)).
`./demo doctor` only reports what the launcher finds; `make demo` and `make chaos` work too where make is
installed. In the demo you sign with a temporary key (role `DEMO_HUMAN`); the scheduler, approvals and
signatures are live, while agent and gate outcomes come from the recording. Rejecting a gate sends the run
down a path the recording does not contain, and it stops honestly instead of inventing an outcome.

The written summary the brief asks for is [FINAL-ENGINEERING-SUMMARY.md](FINAL-ENGINEERING-SUMMARY.md).

## How it works

```mermaid
graph LR
  subgraph REQUIREMENTS
    R1[intake: spec with REQ ids] --> R2{ready + ambiguity gate} --> H1((human answers)) --> R3[finalize spec]
  end
  subgraph ARCHITECTURE_DESIGN
    D1[design, ADRs, OpenAPI] --> D2[task plan -> validated -> spliced]
  end
  subgraph TESTING
    T0[black-box contract; must fail on scaffold; frozen]
    T1[acceptance + hidden holdout, clean sandbox]
    T2[security + ticket constraints]
    T3[review: findings block only with a failing repro]
    T4[quality: verify + mutation score]
  end
  subgraph IMPLEMENTATION
    I1[task 1] --> I2[task ...] --> In[task n]
  end
  subgraph DOCUMENTATION
    W1[draft docs] --> W2[finalize docs]
  end
  subgraph RELEASE_READINESS
    RR[definition of done, change record, error budget] --> H3((human sign-off))
  end
  R3 --> D1 & W1
  D1 --> T0 & D2
  T0 & D2 --> H2((human: spec + contract + plan)) --> I1
  In --> T1 & T2 & T3 & T4 --> J{all pass}
  J -- fail: rework with feedback --> In
  J --> W2 --> RR
```

- **Parallel in three places:** docs drafting alongside design and build; four verifiers after
  implementation; contract authoring alongside planning, synchronized at one human gate.
- **Pure scheduler:** `(state, event) -> (state, commands)`, no clock or I/O; the run state is a fold of
  an append-only, hash-chained event log, so replay is exact. Crash-resume re-issues in-flight work: an effect
  can repeat after a crash (at-least-once; see [LIMITATIONS](LIMITATIONS.md)).
- **One gateway:** agents run on headless Claude Code with every built-in tool disabled; the gateway is
  their only tool (typed, policy-checked, sandboxed, logged). Two of its tools run the build, which executes
  the agent's own code inside the no-network sandbox; what that code changes reaches the main workspace only
  through the role's path rules.
- **Single writer:** every attempt works in its own disposable sandbox; the orchestrator applies its
  patch only after checks pass.
- **Signed approvals:** `ssh-keygen -Y sign` over artifact digests, policy hash, graph hash and a nonce;
  any change voids the approval, and a newer attempt voids the older request; every recorded decision is
  re-verified against the run's own trust set before it counts; a timeout stops the run safely.
- **Re-planning by declared inputs:** each node declares the requirements and organisational inputs it
  depends on; when one changes, only the nodes that declare it (and what follows them) get a new version,
  and the rest is reused with its approvals.

Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (components, node lifecycle, the record, a recorded
re-plan, failure handling, scale) and the [ADRs](docs/adr/).

## The brief's orchestration requirements, one by one

| The brief asks for | How it is done | Where to check it |
|---|---|---|
| An explicit dependency graph with entry and exit gates | A versioned YAML graph of six stages; gates are nodes; the planner's task graph is validated and spliced in at run time | [`graph/sdlc.v3.yaml`](graph/sdlc.v3.yaml); `graph/GraphSpec.java` |
| Sequential and parallel paths with synchronization | Three parallel regions, joined at a human gate and at an all-must-pass join; a failing branch cancels its siblings | The timeline in any report; `make chaos` ("parallel branch fails") |
| Non-linear, stateful execution | Bounded rework loops, clarification, design rejection, run-time splice, durable waits; state is a fold of the event log | `engine/Scheduler.java`; [ARCHITECTURE](docs/ARCHITECTURE.md#orchestration-model) |
| Cross-stage context and decision lineage | Requirement ids flow from ticket to spec, tasks, commits, tests, gates and approvals | `make lineage RUN=<id> REQ=REQ-003` (example below) |
| Human approval checkpoints for high-impact actions | Three gates need an ssh signature bound to the digests of what was reviewed, the policy and the graph, verified against the run's own trust set; a change to the packet before signing, or a newer request, voids it; a missing one stops the run. Escalations need a person's decision | [ADR-004](docs/adr/0004-signed-approvals.md); `make demo`; "Who approved what" below |
| Bounded retries and fallback | Retry with feedback, then a fresh context at higher effort, then a person; backoff with jitter; a circuit breaker per dependency | [ARCHITECTURE, failure handling](docs/ARCHITECTURE.md#failure-handling); `engine/Scheduler.java`; `make chaos` ("provider outage") |
| Rollback | Every attempt works in a disposable sandbox; only an accepted patch reaches the main workspace, so rolling back is discarding the sandbox | [ADR-003](docs/adr/0003-single-writer.md); 32 rollbacks in [METRICS](docs/METRICS.md) |
| Safe stop | Running work is cancelled and rolled back; the run is resumable; an approval that times out stops the run instead of guessing | `make chaos` ("approval times out", "stop during fan-out"); [Scenario C report](https://webbervida.github.io/marshal/evidence/scenario-c/c-noanswers-2.html) |
| Policy guardrails for security, compliance and change control | One gateway is the agents' only tool: typed calls, paths by role, content rules; ticket constraints, migration rules and API policy at the security gate | [CONTROLS.md](CONTROLS.md); "Policy and tamper attempts" in any report |
| Observability and traceability of audit quality | An append-only, hash-chained log in Postgres with external anchors (signed git tag, RFC 3161 timestamp); reports are computed only from it | `make verify RUN=<id>` (needs the recording machine's database); from a clone, the [offline verification bundle](evidence/scenario-a/a-trial-4-verification-bundle/VERIFY.txt) |
| Success rate, retry and rollback frequency, MTTR, end-to-end latency | Computed from the log, each with its definition and population | [docs/METRICS.md](docs/METRICS.md) (all 28 runs); "Metrics" in any report |
| Dynamic re-planning when upstream outputs change | Invalidation by declared inputs; an external change is applied only at a safe point | [A recorded example](docs/ARCHITECTURE.md#re-planning-with-a-recorded-example); [ADR-002](docs/adr/0002-req-level-replanning.md) |
| Controlled agent autonomy | Agents propose (plans, patches, tickets); only the orchestrator changes the graph or the main workspace; no code path lets an agent approve | `arch/ArchitectureTest.java`; [CONTROLS.md](CONTROLS.md) rows 1, 2 and 8 |

The brief's other core requirements:

| The brief asks for | Where to check it |
|---|---|
| Requirement understanding: interpret intent, identify ambiguity | The analyst's spec with requirement ids and its clarifying questions (the H1 packet in any report); the readiness gate in `run/Gates.java`; Scenario C |
| Task decomposition with dependencies and sequencing | The planner's task graph, validated (acyclic, one sink, every requirement owned by exactly one task) and spliced into the run: `engine.TasksSpliced` in any report |
| Codebase reasoning for brownfield work | The architect's predicted files scored against the files that changed (Scenario B results below); `run/ImpactBaseline.java` |
| Engineering output: code, API and schema definitions, tests, documentation | [`product/url-shortener/`](product/README.md) |
| Validation and risk control | [docs/TESTING.md](docs/TESTING.md); the risk table in the [summary](FINAL-ENGINEERING-SUMMARY.md) |
| Final engineering summary | [FINAL-ENGINEERING-SUMMARY.md](FINAL-ENGINEERING-SUMMARY.md) |

One requirement traced end to end (`make lineage RUN=a-trial-4 REQ=REQ-003`, shortened):

```
ticket    ["AC-1"]            acceptance criteria this REQ came from
req       REQ-003             Without alias the code is 7 characters of [A-Za-z0-9] generated from SecureRandom, retried on collision.
task      I1                  API-key auth, link creation (basic url rules) and owner read/list/disable
agent     claude-opus-5-5     I1 attempt 1: FINISHED, prompt 260dfc5c94ed
commit    11d08991f578        I1 attempt 1 (patch 09c044f16dec)
test      CreateLinkHttpTest#req003_generatedCodeIsSevenAlphanumerics           frozen contract test
test      CreateLinkHttpTest#req003_manyGeneratedCodesAreDistinctAndAllSucceed  frozen contract test
gate      T1#1 ... T1#5       2 ran, 0 failed (each round)
approval  apr-a1c4b7f3...     granted by ci@marshal.invalid (CI_SCRIPTED_NOT_HUMAN, profile ci)
```

## Scenarios

Every scenario is a ticket run through the same graph. How each is decomposed, orchestrated and validated:
[docs/SCENARIOS.md](docs/SCENARIOS.md).

| Scenario | Ticket | What it shows | Evidence | Command |
|---|---|---|---|---|
| A. Greenfield, well-defined | [URL-101](tickets/URL-101.yaml) | clarifying questions even on a "clear" ticket (unanswered in the recorded run, so the labelled defaults applied), three parallel regions, a frozen black-box contract, task splice, gates, signed approvals | [report](https://webbervida.github.io/marshal/evidence/scenario-a/marshal-a-trial-4.html) | `make demo`, or `make run-a` (live) |
| B1. Brownfield bug | [URL-301](tickets/URL-301.yaml) | reproduce first: the failing test is frozen before the fix | [report](https://webbervida.github.io/marshal/evidence/scenario-b/b1-c1.html) | `tools/run-chain.sh <label>` runs all four in order |
| B2. Brownfield refactor | [URL-302](tickets/URL-302.yaml) | existing tests frozen by ticket constraint, API unchanged | [report](https://webbervida.github.io/marshal/evidence/scenario-b/b2-c1.html) | as above |
| B3. Brownfield enhancement | [URL-303](tickets/URL-303.yaml) | impact analysis, additive API only, a feature flag, a design rejected at the approval gate (by the scripted approver in the recorded run), a colleague's change landing mid-run | [report](https://webbervida.github.io/marshal/evidence/scenario-b/b3-c1.html) | as above |
| B4. Tests and docs | [URL-304](tickets/URL-304.yaml) | zero production-code change, enforced | [report](https://webbervida.github.io/marshal/evidence/scenario-b/b4-c1-r2.html) | as above |
| C. Ambiguous | [URL-201](tickets/URL-201.yaml) | a one-sentence ticket is refused until a person answers its questions with no safe default (four or five, depending on the run). Answered by a person, then designed, built, verified and released under that person's signatures; unanswered, a durable wait and a safe stop at the deadline | [answered](https://webbervida.github.io/marshal/evidence/scenario-c/c-1.html), [no answers](https://webbervida.github.io/marshal/evidence/scenario-c/c-noanswers-2.html) | `APPROVALS=HUMAN tools/run-c.sh goldens/after-b2.bundle`; `NO_ANSWERS=1 ...` for the other path |
| Baseline | URL-101, URL-303, URL-304 | one agent, same contract, tools, sandbox, hidden holdout and gates, no graph | reports linked below | `tools/run-baseline.sh`, `tools/run-baseline-b.sh` |

The live commands need Docker, a local build and model access; their arguments are in
[docs/SETUP.md](docs/SETUP.md).

**Scenario C is the one run with a person at every gate.** Unanswered, the system declines to guess and
stops safely. Answered (`c-1`), a person scoped the vague ticket down to one feature, rejected the first design,
amended the frozen contract twice, decided three escalations and signed the release. Results below.

## Results

Run names: `a-trial-4` is the fourth greenfield run; `c1` is the clean brownfield chain; `r2` is a re-run.
Each comparison is one run per arm. They are paired case studies, not rates.

**"Completed"** below means every stage and gate in the run's graph passed. For the graph runs that includes
a signed release gate. In Scenarios A and B the signer was the scripted approver, whose signature is marked
non-releasable, so each result is a release candidate that a person would still have to sign. In Scenario C
a person signed it. The single-agent graph has no
approval gates.

### Scenario A (greenfield)

| | Marshal (graph, `a-trial-4`) | Single agent (`baseline-4`) |
|---|---|---|
| Outcome | completed; one escalation (review never converged on its own) | completed, first pass |
| Tests in the clean gate / hidden holdout | 436 / 12 of 12 | 256 / 12 of 12 |
| Mutation score | 94% | 87% |
| Defects proven by a failing reproduction | 11, all fixed | not reviewed |
| Checks for 10 of those defects, ported to black-box HTTP and run against the final code | 15 of 15 pass | 12 of 15 pass |
| Wall clock | 1h 57m | 20m |
| List-price cost | $23.73 (21 agent sessions) | $4.43 (1 session) |

Both arms pass the same frozen contract and hidden holdout, so the gates alone cannot tell them apart. The
baseline is about five times cheaper and six times faster; budgets were not matched. What the graph adds is
the review that proves defects, the signed approvals and the record. Three of the defects the reviewer
proved are present in the baseline's final code: an accepted alias that never redirects, an idempotent retry
refused after expiry, and an internationalized host silently retargeted to a different domain
([cross-check](evidence/scenario-a/cross-check/README.md)).
Reports: [Marshal](https://webbervida.github.io/marshal/evidence/scenario-a/marshal-a-trial-4.html), [baseline](https://webbervida.github.io/marshal/evidence/scenario-a/baseline-4.html).

### Scenario B (brownfield chain)

The four brownfield changes ran as one chain (`tools/run-chain.sh`). Each phase started from the previous
phase's frozen output. The four runs in the table contain no operator decision. Every approval came from the
scripted CI approver, which is labelled NOT HUMAN and whose approvals are recorded as not releasable.

| Phase | Outcome | Tests / hidden holdout | Mutation score | Architect's predicted files (precision / recall) | Code-only baseline | Cost |
|---|---|---|---|---|---|---|
| B1 bug | completed; the contract was reworked once at T0 | 438 / 12 of 12 | – | 1.00 / 1.00 | 0.14 / 1.00 | $3.61 |
| B2 refactor | completed, first pass | 547 / 12 of 12 | 94.1% → 94.3% | 1.00 / 1.00 | 0.20 / 0.17 | $4.92 |
| B3 enhancement | completed after the scripted design rejection and an external change mid-run | 653 / 12 of 12 | 94% | 0.96 / 0.96 | 0.20 / 0.07 | $14.11 |
| B4 tests and docs | completed, every node first try; `src/main` byte-identical | 844 / 12 of 12 | 94.8% → 97.0% | n/a (no production change) | n/a | $7.73 |

- **Predicted files** is the brief's codebase reasoning, measured: before any code is written the architect
  names the files it expects to change, and that list is scored against the files that did change. The
  code-only baseline is a ranked shortlist computed from imports, routes, migrations and ticket terms.
- **B3:** a colleague's migration landed while the change was being implemented. The implementer built on
  it and did not duplicate it, and the reviewer proved one defect, which was fixed in one round.
- **B4:** the first B4 run stopped safely at implementation. The plan had given a README-only task to an
  implementer, which may not write docs. The planner now routes documentation-only requirements to the
  writer (BUILD-LOG). The table shows the re-run from the same frozen base; the stopped run is kept as
  evidence.
- **Code-only baseline:** these figures were recomputed after a fix (BUILD-LOG, chain c1).

Reports: [B1](https://webbervida.github.io/marshal/evidence/scenario-b/b1-c1.html), [B2](https://webbervida.github.io/marshal/evidence/scenario-b/b2-c1.html),
[B3](https://webbervida.github.io/marshal/evidence/scenario-b/b3-c1.html), [B4](https://webbervida.github.io/marshal/evidence/scenario-b/b4-c1-r2.html).

**Single agent on the same brownfield work.** B3 and B4 were each also given to one agent
(`tools/run-baseline-b.sh`), with the same base, frozen contract, ticket constraints, sandbox, holdout and
gates. The comparison rule was written in BUILD-LOG before the runs.

| | B3 graph | B3 single agent | B4 graph | B4 single agent |
|---|---|---|---|---|
| Outcome | completed | completed | completed | stopped at the quality gate, waiting for a person |
| Contract, previous version on the new schema, holdout, constraints | all pass | all pass | all pass | all pass |
| Mutation score | 94% | 94% | +2.2 points | +1.9 (ticket requires +2) |
| Database outage on campaign stats | 503, as specified | 500 ([cross-check](evidence/scenario-b/cross-check/README.md)) | – | – |
| Cost | $14.11 | $2.42 | $7.73 | $2.53 |

- **Constraints:** the single agent stayed within the brownfield constraints. They are enforced by the
  sandbox and gates that both arms share, so it could not break them. Governance lives in the platform, not
  in the agent.
- **Cost and gates:** on gate results it nearly matches the graph, at 1/3 to 1/6 of the cost.
- **What the graph added:** a defect that every gate missed, proven by the review and fixed; a ticket
  threshold met instead of missed by 0.1 point; and the spec, design, signed approvals and record.

The honest reading, in both scenarios: the graph's value is governance and defect discovery, not raw
capability, and it costs three to six times as much.
Reports: [B3 single agent](https://webbervida.github.io/marshal/evidence/scenario-b/baseline-b3-1.html),
[B4 single agent](https://webbervida.github.io/marshal/evidence/scenario-b/baseline-b4-1.html).

### Scenario C (ambiguous, answered by a person)

The ticket is one sentence: make links safer, show owners how they perform, maybe custom domains. The analyst
asked five questions with no safe default and the run waited. The owner answered in `answers.yaml`, scoping it
to performance stats only (owner-only total clicks and clicks per day for the last 30 days; safer links and
custom domains deferred to their own tickets, each with a trigger to revisit), and signed. From there:

| | `c-1` |
|---|---|
| Outcome | released, signed by a person |
| What the person decided | answers and H1; **rejected the first design** (stats dates must be UTC); approved the reworked design; **two signed amendments** to a frozen contract test; three escalation decisions; release, accepting four advisory findings as follow-up tickets |
| Tests in the clean gate / hidden holdout | 598 / 12 of 12 |
| Mutation score | 94% |
| Defects the reviewer found with a failing test | two, both privacy, both fixed before the final join (so its count of confirmed blocking findings, the metric used for Scenario A, is 0): an IP-address Referer was stored for new clicks, and one stored by the previous release was returned to owners |
| Architect's predicted files (precision / recall) | 1.00 / 0.67, against 0.33 / 0.17 for the code-only baseline |
| Wall clock / machine time | 5h 00m / 1h 29m; the rest was waiting on a person's decision |
| List-price cost | $10.59 |

What it exposed, all disclosed: the implementer stopped and disputed a frozen test from an earlier ticket that
the new field contradicted, instead of editing it; the person amended the test. The amendment's wording, drafted by
the operating agent, broke the code formatter in a test only a person may change, and a defect in Marshal hid
the cause: the sandbox keeps only the first 256 KB of build output, so the error lines at the end never reached
the agents, and the checks failed in seven rounds with empty feedback until a second signed amendment fixed the format
([LIMITATIONS](LIMITATIONS.md) 25). The UTC rejection reached the architect, who may not edit the spec, so the
new requirement is in the design and tests but not the spec (LIMITATIONS 23).
Report: [c-1](https://webbervida.github.io/marshal/evidence/scenario-c/c-1.html).

### Every run, including the failures

Twenty-eight runs are in the event log. Fourteen completed, seven of them with no decision from outside
the graph. Most of the others were stopped because they exposed a defect in the orchestrator, a gate or a
fixture: [docs/METRICS.md](docs/METRICS.md) has every run, and [BUILD-LOG.md](BUILD-LOG.md) opens with the
fifteen findings that changed the design.

## Who approved what

- **Scenario C (`c-1`) was signed by a person at every step**: H1 (the spec the analyst drafted from the person's answers), the rejection of the
  first design and the approval of the second, both contract amendments, all three escalation decisions and
  the release, each with the owner's own key (`human:owner@marshal.invalid` in the log, role `HUMAN`). The
  decisions are the owner's; the operating agent drafted the wording of the rejection, the amendments and the
  notes at the owner's request, and the answers follow the structure of a fictional sample it showed the owner.
- **In Scenarios A and B no signature was made by a person.** Every human gate (answers to the
  clarifying questions; the spec with its contract and plan; the release) was signed by the scripted CI
  approver, and the one design rejection was scripted too. That approver is a registered principal with its
  own key and the role `CI_SCRIPTED_NOT_HUMAN`; the log says so on every approval, and its approvals are
  recorded as not releasable. Nobody answered the clarifying questions in the greenfield run: the analyst's
  defaults applied and are labelled as such in the spec.
- **Operator decisions were made by the agent that operated the orchestrator during development**, through
  the same CLI a person would use. The CLI records the operating-system user, so they appear as
  `human:<user>`. Most carry a note saying the agent made them; a few early ones do not, and BUILD-LOG
  accounts for all of them. Of the runs reported above, only `a-trial-4` contains one (the extra review
  round). The brownfield chain, the three baselines and `c-1` contain none.
- **What is demonstrated is the mechanism**: an approval cannot be forged through the CLI or the
  orchestrator (each is re-verified against the run's own trust set and profile), replayed, or reused after
  the thing it covers changes; a missing approval stops the run; no agent code path can sign. Someone with
  write access to the database itself can append events directly; the hash chain alone does not stop that,
  the external anchors detect it afterwards (see [LIMITATIONS](LIMITATIONS.md)). `make demo` puts
  you in the approver's seat with a real key. Operator commands (stop, resume, resolving an escalation)
  are now signed the same way and recorded under the key's principal, never the operating-system user;
  the runs above, except `c-1`, predate that change.

## Scope: what I considered and deferred

A 2-3 day exercise forces choices. Everything below was weighed, most of it is designed toward, and each was
deferred on purpose to keep the core (orchestration, gates, oversight, the record) finished instead of
spreading it thin. Each item names where the design or the next step is written down.

**Out of scope for an exercise of this size**

- **Deployment.** The pipeline ends at a signed release candidate with a change record; a firm's CD
  pipeline would consume both.
- **A production workflow engine.** A scheduler of about 550 lines keeps every transition visible;
  [ADR-001](docs/adr/0001-hand-rolled-engine.md) says why, and maps it onto Temporal.
- **Real Jira, SSO, CODEOWNERS and a model gateway.** File-backed adapters with the production path named.
- **Security scanners.** The security gate enforces change control on the diff; static analysis and
  dependency scans would be an extra gate fed from the bill of materials ([LIMITATIONS](LIMITATIONS.md), B15).
- **A claim of regulatory compliance.** Controls "map to" OWASP and FINOS items ([CONTROLS.md](CONTROLS.md)).

**Considered, and deferred for time**

| Item | Why it waited | Where the next step is written |
|---|---|---|
| Route by risk: low-risk tickets to a single agent behind the same gates, high-risk ones through the graph | The runs had to show the trade-off first (the single agent matched most gates at 1/3 to 1/6 of the cost); both paths run today, the routing rule does not exist | [FINAL-ENGINEERING-SUMMARY](FINAL-ENGINEERING-SUMMARY.md), "the trade-off" |
| A fairer comparison: a single agent with the same reviewer and rework budget | Built (`graph/baseline-reviewed.v1.yaml`) and smoke-tested once; its rule was timestamped before any recorded run; the recorded comparison is not done | [docs/COMPARISON-RULE.md](docs/COMPARISON-RULE.md); [LIMITATIONS](LIMITATIONS.md) 9 |
| Repeated runs per arm, so results carry confidence intervals | Cost and time; one clean run per arm is reported as a case study | [LIMITATIONS](LIMITATIONS.md) 3 |
| Re-recording Scenarios A and B on the hardened build | The last hardening pass came after those recordings; it is covered by tests, not by a recorded run | [LIMITATIONS](LIMITATIONS.md) 22 |
| Stronger isolation: gVisor or Firecracker, holdout tests in their own JVM | Docker with no network was enough to show the boundary | [LIMITATIONS](LIMITATIONS.md) 6 |
| Exactly-once crash recovery (an effect ledger) | Replay is exact; live recovery is at-least-once, and its windows are listed | [LIMITATIONS](LIMITATIONS.md) 20 |
| An insert-only database role and every approval anchored externally | The demo runs as the database owner; anchors detect rewrites after the fact | [LIMITATIONS](LIMITATIONS.md) 5 |
| Hidden tests per brownfield ticket | Scenario A's holdout runs as a regression check instead | [LIMITATIONS](LIMITATIONS.md) 9 |
| A prompt-injection corpus with a measured hijack rate | The defences are tested case by case, not as a rate | [LIMITATIONS](LIMITATIONS.md) 6 |
| A review UI for approval packets | People review a packet directory and sign on the command line | [LIMITATIONS](LIMITATIONS.md) 14 |
| Early cutoff in re-planning | A re-plan re-runs every node whose inputs changed, even if its tests would still pass | [LIMITATIONS](LIMITATIONS.md) 13 |
| Routing a rejection by what it changes: a new or changed requirement to the analyst, a design change to the architect | Found in the recorded Scenario C run: a rejection asking for a requirement reached the architect, who may not edit the spec, and recorded it in the design instead | [LIMITATIONS](LIMITATIONS.md) 23 |
| Validating answers before H1 can be signed: every question without a safe default addressed, and the answerer is the signer | Answers are free text on purpose (the analyst structures them); today a missed answer is caught by the person reviewing the spec at H2, a check would catch it earlier | [`tickets/URL-201.answers.template.yaml`](tickets/URL-201.answers.template.yaml); `run/Gates.java` |
| Several hosts, with a queue at the single integration point | All state is in the log, so this is a change of executor | [ARCHITECTURE, concurrency and scale](docs/ARCHITECTURE.md#concurrency-and-scale) |

Full register of limits: [LIMITATIONS.md](LIMITATIONS.md).

## Where to look, by evaluation criterion

| Brief §6 criterion | Where |
|---|---|
| Effectiveness of agentic orchestration | `orchestrator/src/main/java/dev/marshal/engine/Scheduler.java`, [`graph/sdlc.v3.yaml`](graph/sdlc.v3.yaml), `make chaos`, the table of orchestration requirements above |
| Architecture and system design | [ARCHITECTURE.md](docs/ARCHITECTURE.md), [ADRs](docs/adr/) |
| Depth of decomposition and execution | [SCENARIOS.md](docs/SCENARIOS.md); the planner's task splice and requirement coverage check (`run/LiveExecutor.java`); timelines in the reports |
| Realism and quality of outputs | [`product/url-shortener/`](product/README.md); gate results and the hidden holdout in the reports |
| Validation and risk management | [TESTING.md](docs/TESTING.md), `run/Gates.java`, [CONTROLS.md](CONTROLS.md), the risk table in the [summary](FINAL-ENGINEERING-SUMMARY.md) |
| Clarity and defensibility of decisions | [ADRs](docs/adr/), [LIMITATIONS.md](LIMITATIONS.md) |
| Core engineering principles | ArchUnit boundaries, 314 tests (`make test`), `make chaos`, `make verify` |
| Engineering judgment | "Scope: what I considered and deferred" above; [BUILD-LOG.md](BUILD-LOG.md) (what went wrong and how it was fixed) |

Java paths without a directory are under `orchestrator/src/main/java/dev/marshal/` (tests under
`orchestrator/src/test/java/dev/marshal/`).

## Glossary

- **Gate:** a deterministic check (build, tests, constraint checks) run in a fresh sandbox. The one exception
  is the join after review: it decides deterministically, but it relies on the reviewer model's own
  severity and impact labels, and a finding blocks only if its reproducing test actually fails.
- **Contract:** black-box HTTP tests written from the requirements before implementation, then frozen and
  hashed. Agents cannot edit them.
- **Holdout:** hidden tests written against the ticket; agents never see them.
- **Mutation score:** the share of small deliberate bugs injected into the code that the tests catch (PIT).
- **Previous version on the new schema (N-1):** the prior release's tests run against the migrated
  database, to show a rollback of the application would still work.
- **Safe stop (`STOPPED_SAFE`):** running work cancelled and rolled back; resumable; distinct from failed.
- **Escalation:** the run stops and asks a person, after the automatic steps are used up or cannot help.
- **Anchor:** an external witness of the log's head (signed git tag, RFC 3161 timestamp).
- **Node ids:** R = requirements, D = design and planning, T0 = contract, I = implementation tasks,
  T1 to T4 = verifiers, J = join, W = documentation, RR = release readiness, H1 to H3 = human gates.
- **Policy rule codes in the reports:** `AUT-01` tool not available to the role; `AUT-02` path outside the
  role's write list; `SEC-02` unsafe path (traversal, absolute, symlink); `SEC-03` protected path (frozen
  contract, build and test configuration, policy); `SEC-05` invisible or bidirectional characters; `SEC-06`
  secret-shaped string; `SEC-07` unsafe test filter; `CHG-01`, `CHG-02` build or test configuration change
  needing approval; `CHG-07` path frozen by the ticket; `CMP-03`, `CMP-05` outbound network call or
  sensitive-data logging in production code; `BUD-01` budget exhausted.

How this was built, including what the AI got wrong: [BUILD-LOG.md](BUILD-LOG.md) and [AI_USAGE.md](AI_USAGE.md).
