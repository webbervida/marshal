# Build log

What was built, by whom, and what was accepted or rejected. AI tools are named per entry.
"Agent" means Claude Code (Opus 5.5) working on this repo; "Will" means the human owner.
Entries marked *agent* were written by the agent under the owner's direction; the owner made and reviewed the
decisions they record (scope, trade-offs, what to accept or reject), not every line of code.

The log is long because it is the working record. The next section is the short version; the dated entries
below it are the detail, in the order things happened.

## The short version: what running it for real found

Twenty-eight runs are in the event log ([docs/METRICS.md](docs/METRICS.md)). Half completed.
Most of the rest were stopped because they exposed a defect, and nearly every defect was in the orchestrator,
a gate or a fixture, not in the agents' work. The ones that changed the design:

| # | What happened | What it showed | What changed |
|---|---|---|---|
| 1 | A single agent refused to special-case a frozen contract test that no implementation could pass, and filed a dispute with the cause | The contract self-check accepted a test that failed on the scaffold for the wrong reason, and there was no way to amend a frozen contract | The freeze rejects tests whose own code throws; a dispute escalates at once; `marshal amend-contract` changes a frozen contract only under a signed approval |
| 2 | A gate crashed, and the scheduler sent the code back for rework three times | A gate's own failure was treated as the code's failure | A gate that cannot run retries itself and then escalates. It never reworks the code |
| 3 | Both arms failed the same hidden holdout test | The holdout was wrong (a 33-character "valid" alias against a limit of 32) | Fixed and disclosed; both arms re-measured. The holdout is treated as an instrument that can itself be faulty |
| 4 | A gate failed with empty feedback, and the implementer, guessing, deleted a colleague's merged migration | Blind rework does damage; a gate must never fail without saying why | Paths touched by an external change are denied to agents for the rest of the run; the security gate flags any revert; feedback leads with the root cause |
| 5 | A finding that only an approval could clear was sent to rework four times ($19 spent) | Rework cannot grant an approval | A gate failing only on approval-only findings escalates immediately |
| 6 | A human rejection reached the reworked node as "rejected", without the reason | The reason was inside the signed payload and was never passed on | Fixed, with a test asserting the reason reaches the retry |
| 7 | A plan told an implementer to do something no agent may do (run mutation testing; write a README) and the agent reported blocked twice | A repeated "blocked" is information, not a transient failure | It escalates at once; the planner routes documentation-only requirements to the writer |
| 8 | A refactor ticket escalated at the contract step | "The test must fail first" cannot apply to a behaviour-preserving change | Tickets declare the contract direction: reproduce-first, or characterization that must pass on the base |
| 9 | A colleague's change restored the same index the approved design was about to add | An upstream change can collide with an approved design | The implementer adapts its own unreleased files, discloses the departure and files a design-record ticket; the alternative (send the design back for a new signature) is recorded as the stricter option |
| 10 | The reviewer kept proving new defects every round (7, 2, 1, 2) and the join ran out of rework rounds | Review does not converge by itself on an open-ended ticket | Left as a known limit; severity tiers or a review budget are the candidate fixes |
| 11 | After a resume, the log showed an approval request that was never opened | The loop computed in-flight commands before folding events that arrived while it was down | Fold first; a test fails on the old order. An audit trail should not show things that did not happen |
| 12 | The ambiguous ticket would have been built from guesses when run unattended | The scripted approver approved clarifying questions with no answers | Questions carry `default_safe`; with an unsafe one unanswered the scripted approver abstains and the run waits, then stops safely |
| 13 | In the answered Scenario C run, the checks failed seven rounds in a row with empty feedback, and the implementer said in writing it could not see why | The sandbox keeps the first 256 KB of output; `mvn verify` writes about 950 KB, so the error lines at the end were cut. The error itself came from a contract amendment, drafted by the operating agent and signed by the owner, that broke the formatter in a frozen test | Found by re-running the build by hand in the same sandbox; a second signed amendment fixed the format. The output cap is not fixed in the recorded jar (LIMITATIONS 25) |
| 14 | A person rejected a design to add a requirement (stats dates are UTC), and the requirement never reached the spec | An H2 rejection goes to the architect, who may not write the spec; it recorded the requirement in the design, an ADR and the tests instead, and said so | Not fixed: route a rejection by what it changes (LIMITATIONS 23) |
| 15 | An adversarial code review, after every recorded run, broke the patch filter: code the build ran set an external diff driver in the attempt's git configuration and wrote a patch that edited `pom.xml` and deleted the reviewer's proof test | The filter trusted git inside a sandbox whose configuration the agent's own code could change | The orchestrator resets that configuration, disables external diff and textconv, and checks every patch path again in Java (`PatchScopeTest`); the review's exploit, re-run against the fixed build, produced only the legitimate change (LIMITATIONS 6) |

**Decisions recorded as `human:<user>` that the agent operator made.** While the orchestrator was being
debugged, the agent operating it stopped runs, resumed them and resolved escalations through the same CLI a
person would use, and the CLI records the operating-system user. Most say so in their own note in the log
("operator (agent, disclosed)" or similar); three early ones do not, and are accounted for here. From the
event log:

- 13 escalation decisions across 11 runs, the stops and resumes of `a-trial-3`, and one stop of `b3-trial-1`.
  The three notes without the disclosure wording are one in `a-trial-3` (the gate environment fix) and the
  two re-measurements in `baseline-3`.
- In the runs whose results are in the README: one, the extra review round in `a-trial-4`. The brownfield
  chain (`b1-c1`, `b2-c1`, `b3-c1`, `b4-c1-r2`) and the baselines `baseline-4`, `baseline-b3-1` and
  `baseline-b4-1` contain none.
- None is an approval of a spec, a design, a plan or a release. Those gates were signed only by the scripted
  CI approver, which is labelled NOT HUMAN in the log and cannot release.

No signature in Scenarios A and B was made by a person. In Scenario C's answered run (`c-1`) every signature
and operator decision was the owner's, made with the owner's key; see the 2026-12-08 entry. The README says the
same under "Who approved what".

## 2026-12-03

**Seeded scaffold + sandbox image** (agent)
- Scaffold: Spring Boot 4.1.3 / Java 21, Error Prone, Spotless, ArchUnit, JaCoCo, PIT, CycloneDX. One non-domain
  `GET /api/v1/ping` slice with three test styles (unit, web slice, black-box HTTP).
- Removed jqwik before first use: its test output prints text addressed to AI agents, which does not belong in
  build output that agents read. Property tests use plain JUnit with seeded randomness instead.
- Sandbox: Postgres 17 base pinned by digest + JDK 21 + Maven; `.m2` warmed by a real full build. Verified under
  `--network none`, read-only root, all capabilities dropped, non-root, tmpfs workspace and PGDATA.
- Host has only a Java 21 *runtime*; Marshal builds in a pinned `maven:3.9-eclipse-temurin-21` container (`tools/mvn`).

**Gateway + spike** (agent)
- Gateway = hand-written stdio MCP server; typed tools; path policy (SEC-02/03), content policy (SEC-05/06).
- Headless Claude Code verified: `--tools ""` + `--strict-mcp-config` leaves exactly the 10 gateway tools
  (recorded in the session's init event); user settings/hooks excluded with `--setting-sources project`.
- Contract self-check: 6 frozen tests fail 6/6 on the bare scaffold; pass (with 5 holdout tests) on a hand-written
  reference slice.
- Spike run `spike-20261203T165355Z`: 196 s agent time, 57 turns, 56 gateway calls, 0 denials; full `verify` green;
  holdout 5/5 in a fresh sandbox. List-price equivalent $0.84 (run on a subscription plan).
- Found by the spike: the scaffold lacked `.gitignore` (diff included `target/`), and an agent could have written a
  `.gitignore` to hide files from the reviewed diff. Fixed: scaffold `.gitignore`; `.gitignore`/`.gitattributes`
  added to denied write paths.

**Event store** (agent subagent)
- Postgres append-only event log, per-run hash chain, content-addressed blobs; UPDATE/DELETE/TRUNCATE rejected by
  trigger. 45 tests against real Postgres 17, including: a full rewrite with recomputed hashes passes local verify
  (by design; only external anchors catch it).

**Engine** (agent)
- Scheduler is a pure step function `(state, event) -> (state, commands)`; no clock, no I/O; retry jitter derived from
  the idempotency key. 15 scenario tests + a 500-seed property test (random DAGs, random faults, random stops): deps
  respected, no effect issued twice, every failed agent attempt compensated exactly once, live state == replay.
- The property test's first version had a vacuous compensation invariant (could never fail). Caught on review and
  rewritten to check each failed attempt's own compensation key, with a non-vacuity floor.
- Found by the tests: rejecting the design after the task DAG was spliced in broke re-decomposition. Fixed by
  recomputing splices from the base graph (`RunState.previewSplice`).
- Orchestrator loop folds strictly in log order, including events other processes append (approvals, stop), so the
  live state always equals a replay. Found before first run while writing the loop; covered by a test that approves
  from "another process" and a crash-mid-node resume test.

**Live executor** (agent)
- Design change during the build: parallel agent nodes (docs, design, contract) originally shared one workspace,
  so a compensation (git reset) of one could erase another's work. Now every attempt runs in its own disposable
  sandbox; the orchestrator is the single writer and applies the attempt's patch, filtered to the role's allowed
  paths. Compensation = discard the attempt sandbox.
- Approvals in unattended runs are real ssh signatures by a key registered as CI_SCRIPTED_NOT_HUMAN (profile `ci`,
  non-releasable), not a bypass.

**Trial `a-trial-1`** (stopped by agent; events exported to `runs/a-trial-1/events.export.jsonl`)
- The analyst agent produced 43 REQs and 5 clarifying questions in 89 s. The questions exposed real gaps in the
  ticket (idempotency-key reuse with a different body, reserved-word case, self-host definition, metric name, owner
  API 404s). Ticket URL-101 was tightened with those answers (Scenario A is the well-defined scenario).
- Bug in our own Definition-of-Ready gate: it read `source: [AC-1]` (a YAML list) as empty and reported every
  criterion uncovered. The engine did the right thing with wrong feedback (rework to the analyst). Fixed.
- Mistake in our own process: the orchestrator's store tests were pointed at the live event-log database once and
  left test runs in it. The log is append-only by design, so the database was recreated; tests now use
  `marshal_test`.
- New rule from this: holdout tests may only assert what the ticket states. The first holdout draft assumed a stats
  field name the ticket did not specify; the ticket now specifies the response shapes.

**Trial `a-trial-2`** (agent; in progress at time of writing)
- R1 → R2 (DoR passed) → 5 new clarifying questions (past `expiresAt`, uncached code while the DB is down, repeated
  DELETE, status for malformed input, what counts toward the rate limit). Unattended, so R3 applied each recommended
  default and labelled it `default_accepted`.
- Bug (ours): the CI approver signed on a background thread and the orchestrator exited ("waiting on a human")
  before the signature was written. Fixed: CI signing is synchronous, pending requests are re-signed on resume, and
  the loop folds late events once more before exiting. The run was then resumed from its log: the durable wait
  worked across a process exit.
- Parallel region 1 observed live: W1 (docs draft) ran alongside D1 (design); D2 (plan) and T0 (contract) ran in
  parallel and synced at H2.
- T0 wrote 81 black-box tests in 10 classes; contract self-check: 2/81 passed on the bare scaffold (<= 10% allowed),
  frozen into `contract.lock.json`. H2 approved by the scripted CI key (signature recorded, role
  CI_SCRIPTED_NOT_HUMAN).
- Determinism bug (ours), found by rebuilding the run in a new JVM: `Set.copyOf` iteration order is randomized per
  JVM and leaked into the graph hash, so the same spliced graph hashed differently in two processes. Fixed (REQ sets
  are sorted) with a regression test that computes the hash in a separate JVM. This run's log was written by the
  old code, so it cannot be rebuilt by the fixed version; it is kept as a development trial, not as evidence.
- Race (ours), found by a record/replay test: approval requests read the graph hash from a field refreshed only on
  idle ticks. Now the scheduler puts the graph hash into the RequestApproval command itself.
- Evidence bug (ours): gateway calls were stamped with ingestion time. Now the call time is kept as `called_at`.
- The hand-written holdout was not in the house format, so `verify` (Spotless check) would have failed every
  implementation for a reason unrelated to the code. Formatted with the project's Spotless config.

**Other** (agent)
- ArchUnit rules for the orchestrator itself (engine pure: no I/O, no clock, no randomness; agents and gateway
  cannot depend on approvals; store depends on nothing above it): 7 rules, all green on first run.
- Chaos matrix (`make chaos`): 7/7 cases pass through the real orchestrator.
- REQ-level re-planner (pure) with 7 tests; a re-plan never reopens a finished run.
- `docs/ARCHITECTURE.md` drafted; it claimed plan REQ coverage was validated when it was not yet, so the check was
  implemented (every REQ owned by exactly one task, no unknown REQs).

**Trial `a-trial-2` stopped; trial `a-trial-3` started** (agent)
- The first implementation task hung: its migration used `CREATE INDEX CONCURRENTLY` (the right zero-downtime
  pattern), and Flyway kept a transaction open on its lock connection, so the index build waited forever. Diagnosed
  from a thread dump of the test JVM and `pg_stat_activity` in the attempt sandbox. The defect was in our scaffold
  (the golden path must make the recommended pattern work): `spring.flyway.postgresql.transactional-lock: false`,
  verified with a real concurrent-index migration in the sandbox.
- The gateway now reports what the database was blocked on when a test run times out, and stops the stuck JVM.
- Gateway UX: the implementer joined test classes with `+`; Surefire wants commas. The tool description and the
  error message now say so.
- Both trial 2 and baseline 1 were stopped: the baseline must use the same scaffold version as the Marshal run it is
  compared with. Trial 3 and a new baseline use the fixed scaffold (with `CONVENTIONS.md`, which trial 2 lacked).
- Our mistake: stopping runs with `pkill -f` on a pattern that also matched the controlling shell. Harmless here;
  noted.
- Brownfield design gap found before any B run: the contract self-check required every contract test to fail on the
  base, which a golden base (already passing its own contract) never would. Now only tests new in the change must
  fail on the base; a behaviour-preserving ticket may add none; contract files frozen at the base are denied to
  every role (changing them is high-impact action #2).

**Org realism and versioning** (agent)
- Graph files are now versioned and immutable once a run used them (`graph/HASHES` + a test). Found when adding
  input declarations to `sdlc.v1.yaml` while trial 3 was running on it: a rebuild of trial 3 would have failed
  exactly like trial 2's. v1 restored byte-for-byte (hash verified against the run's record); changes went to v2;
  each run records its graph file and `status` uses it.
- External changes (a colleague merges, the platform team releases a library, house rules change) are recorded
  as events, applied by the orchestrator only at a safe point (no implementation task writing), then re-planned
  on the changed org-context key. A new chaos case found that the orchestrator only looked for them when idle,
  so a fast run could finish on stale code; it now checks at every node completion. Chaos matrix: 8/8, also in
  the JUnit suite.
- Brownfield checks: zero-downtime migration lint, N-1 check (the previous version's tests on the new schema),
  change-freeze calendar with break-glass, feature-flag default-off, CODEOWNERS routing to a platform approver,
  other teams' tests and org files frozen. Agents can `propose_ticket` for out-of-scope work.

**A defect in the frozen contract, caught by an agent** (agent)
- Baseline 2 (one agent, same frozen contract as trial 3) implemented the ticket (243/244 of its tests green by its own
  report) and then refused to special-case the last one: `req035_statsDatesAreUtcIsoDates` builds
  `Set.of(before, after)`, which throws whenever both dates are the same day, so no implementation can pass it. The
  agent filed `dispute_test` with the exact cause and fix. This is the behaviour the design asks for.
- Gaps this exposed in our code, all fixed: (1) the contract self-check accepted the test because it did fail on the
  scaffold, for the wrong reason; the freeze now rejects tests whose own code throws test-logic exceptions
  (`contract.lint`). (2) A blocked attempt with a dispute burned retries; it now escalates straight to a person
  with the dispute text. (3) The baseline's work was discarded when it finished "blocked" and the measurement gates
  never ran; the baseline is now applied and measured however it finishes. (4) There was no way to change a frozen
  contract: `marshal amend-contract` binds the patch into a signed FROZEN_CONTRACT_CHANGE approval; the run applies
  it at a safe point and re-locks the contract.
- Also from trial 3's history: the docs-draft task named the OpenAPI document as a source although it runs in
  parallel with the design (task text fixed); the scaffold cites an ADR that is not in the app's workspace (fix
  deferred so the next baseline uses the same scaffold as trial 3).
- Trial 3 operations, done by the agent acting as operator (attributed `human:<os-user>` because the CLI ran as that OS
  user; disclosed here): safe stop after I3 (I4 cancelled and compensated); the amendment signed with the run's
  CI key (role CI_SCRIPTED_NOT_HUMAN, non-releasable; needs human review); resume from the log.
- Two more bugs found doing it, both ours: (1) resume used the new default graph (v2) instead of the graph the run
  started on, so the splice hash check refused to fold (correctly). `run` now loads the recorded graph and refuses to
  resume unless its hash equals the one in RunStarted. (2) The single-writer safe point treated a node marked
  RUNNING as writing even right after a resume, when no attempt sandbox exists yet, so the amendment was deferred and
  I4 restarted on the old contract. The safe point now checks for a live attempt sandbox. After a second safe stop the
  amendment was applied and re-locked before I4's next attempt cloned the workspace (verified in its sandbox).
- Baseline 3 started on the same amended, re-locked contract (lock files byte-identical), same scaffold and image.
  Its orchestrator build differs from trial 3's only in how the baseline installs the contract (from the source
  run's workspace instead of the H2 packet, so amendments are included).

**First full fan-out: gate bugs (ours) and an instrument defect (ours)** (agent)
- Trial 3 completed all five implementation tasks (I1–I3 first pass; I4 after the contract amendment). The testing
  fan-out then exposed four orchestrator bugs: (1) `git grep` exits 1 when there is no match (the clean case), which
  the security gate treated as a crash; (2) the scheduler treated a gate's own crash as a code failure and sent the
  last task back for rework three times (empty patches each time). A crashing gate now retries itself and then
  escalates; it never reworks the code; (3) Surefire names tests that take parameters `method(Type)`, so two frozen
  tests looked "not executed"; names are normalized; (4) patches and the reviewer's diff were cut at the 256 KB text
  cap ("corrupt patch"); git output for patches and diffs is now binary-safe and uncapped, and the reviewer's input
  file is no longer treated as its output.
- Both arms failed the same hidden holdout test on AC-3. The defect was in our holdout: its "valid" alias was 33
  characters, over the ticket's 32 limit, and both implementations correctly rejected it. Fixed (32 characters). The
  holdout is a measuring instrument; this change is disclosed and both arms were re-measured with it.
- Baseline 3 (one agent, raw ticket, same amended contract): implemented the whole ticket in one 18-minute session,
  $5.20 at list price, its own full suite green, mutation score 88%. Both arms re-measured after the fixes; results
  in each run's evidence.
- A resume requested while a stop was still compensating is ignored by design (only a fully stopped run resumes); it
  had to be re-issued. Worth a clearer CLI message.
- The reviewer (Sonnet) found a real concurrency bug in trial 3: two concurrent retries with the same Idempotency-Key
  could answer 409 alias-taken instead of 200 with the same link, because the link row is inserted before the key row.
  It wrote a reproducing test that failed, so the join blocked and sent the last task back with the finding. (The
  baseline arm has no reviewer; nothing would have caught this there.)
- The fix round then failed in the clean gate with "Failed to load ApplicationContext". Two causes, both ours:
  (1) the sandbox Postgres allowed 100 connections; the suite caches about ten Spring contexts with ten pooled
  connections each, and the fix added one more test configuration; raised to 400; (2) a 296 KB Surefire report was
  cut at the 256 KB text cap and could not be parsed; reports are now read binary-safe. And the agent could not see
  why: the feedback clipped the message before the root cause. Feedback now leads with the deepest "Caused by".
- Instrument faults also consumed the acceptance gate's rework budget (earlier rounds failed only because of our
  manifest-naming bug), so it escalated. A person (the agent operator, disclosed) resolved it with retry.

**Trial 3 SUCCEEDED; first verified anchor; trial 4 started** (agent)
- Trial 3 finished all six stages: 340 tests in the clean gate (12/12 hidden holdout), 0 security findings, mutation
  score 86%, 16 advisory review findings, change record, signed sign-off (CI key, non-releasable). The reviewer found a
  second real bug (referrer host lost for non-strict Referer values) with a failing reproduction; the join escalated on
  its rework limit; the operator (agent, disclosed) granted one more round with guidance.
- Semantics fixed on the way: retrying an escalated gate used to re-run only the gate (which fails the same way); it
  now grants one more rework round and passes the person's guidance to the reworked task. Checked replay-safe on
  trial 3's log before resuming (the only earlier gate resolution was never followed by a rework decision).
- Metrics (n=1, illustrative): 35 agent sessions, $26.45 list price, 91% cache reads, 21 policy denials in 1,479 tool
  calls, max 4 nodes in parallel, MTTR p50 9m37s (n=14). Wall clock 2h07m includes our stops and fixes.
- Anchored: ssh-signed git tag + DigiCert RFC 3161 timestamp on the log head; `verify --anchors` = OK. The first
  verify attempt failed because the approval signers file does not permit the `git` signature namespace (key
  separation working as intended); a git-namespace signers entry was added for anchor tags.
- Trial 3's recording is not a good grader demo: its history includes our stops, fixes and human resolutions, which a
  replay cannot reproduce (it stops honestly at the first one). Trial 4 is a clean run for the demo recording, with
  baseline 4 on the same contract, scaffold and image.
- Known metric bugs: the baseline is replayed against the SDLC graph instead of its own; `review.blocking_confirmed`
  counts only the latest review, so the two confirmed bugs above do not show.

**Baseline 4 SUCCEEDED; trial 4 escalated at the review join** (agent)
- Baseline 4 (one agent, same frozen contract of 61 tests, scaffold, image and gates) passed every gate first time.
- Trial 4: all tasks green; the four verifiers passed each round, but the reviewer confirmed new defects with
  failing reproductions in every round (7, then 2, then 1, then 2: twelve in all, e.g. compatibility characters in
  the host bypassing the blocked-host check, `/error` shadowing a valid alias, a carrier-pinning cache load on
  virtual threads, expiresAt precision differing between create and replay, out-of-range ports). The join
  escalated on its rework limit (3).
- The operator (agent, disclosed) granted one more round with `marshal resolve --retry`, naming the two open
  findings (F8, F19) as guidance, and continued the run. So trial 4's recording also contains a human resolution;
  the demo replay will stop there unless replay learns to re-apply recorded resolutions.
- Observation, not yet acted on: review never converges by itself on this ticket; each round finds edge cases
  the previous one did not look at. Options for a later graph version: severity-tiered blocking, or a fixed
  review budget after which findings become follow-up tickets.
- Demo replay now re-applies recorded escalation decisions: at an escalation the demo shows the recorded decision,
  principal and guidance, and the person running the demo repeats it (signed into the log under the demo
  principal) or stops. The demo also loads the graph the recorded run used instead of a fixed default. Checked
  against trial 3's recording: the first resolution re-applies; the replay then diverges where trial 3's history
  contains mid-run environment fixes, and stops honestly. 236 tests pass.

**Trial 4 SUCCEEDED; clean demo recording** (agent)
- After the granted round the review found nothing new that blocks (10 advisory findings); all six stages passed.
  Clean gate: 436 tests, 0 skipped, hidden holdout 12/12; 0 security findings; mutation score 94% (224/237);
  11 distinct reviewer-confirmed defects with failing reproductions (12 findings, two share a reproduction).
- Metrics (n=1, illustrative): 21 agent sessions, $23.73 list price, 93% cache reads, 15 policy denials in 1,105
  tool calls, one escalation (the join), wall clock 1h57m, first-pass node rate 94.7%.
- Baseline 4 on the same contract: 256 tests, holdout 12/12, mutation 87%, $4.43, one session, no reviewer.
- Anchored (signed git tag + DigiCert timestamp on seq 1348); `verify --anchors` OK; offline bundle written.
- Trial 4 exported as `recordings/scenario-a`; `make demo-ci` replays it to SUCCEEDED (H1, H2, the recorded J
  decision, H3), chain intact. Trial 3's recording is kept beside its run, not shipped.
- `runs/` is not versioned, so the shipped evidence (both reports and the verification bundle) is copied to
  `evidence/scenario-a/`.

**Cross-check of reviewer findings against the baseline** (agent)
- Ported trial 4's reviewer reproductions to black-box HTTP on the frozen contract's helpers (15 checks, F9
  not portable) and ran them offline in the sandbox image against both final workspaces: Marshal 15/15, the
  baseline 12/15. The baseline ships F4 (`/error` alias answers 500), F6 (idempotent replay after expiry is
  400) and F15 (IDNA2003 retargets `faß.de` to `fass.de`). Details: `evidence/scenario-a/cross-check/`.

**Golden base v1 and the legacy patch** (agent)
- The legacy patch (`brownfield/legacy/legacy-v1.patch`) was DRAFTED BY THE AGENT OPERATOR, not by the project
  owner, and is pending the owner's review; its header says so and the golden commit message points at it.
  `marshal golden` previously labelled every legacy patch "human-written"; it now says "authorship in the patch
  header", and SCENARIOS.md no longer calls it human.
- Contents, on top of trial 4's final workspace: RedirectService and StatsService folded into LinkService (258
  lines); expired links answer 404 (and the tests asserting 410 for expiry removed, which is how the bug got
  through); V5 drops the click index the stats query uses; stale README configuration plus a note that
  contradicts house rule 1; the org fixtures (house rules, CODEOWNERS, release calendar, two other-team tests);
  Scenario A's spec/, plan/ and review/ removed so the brownfield architect starts cold.
- Checked in the sandbox image: full `mvn verify` passes on the result (411 tests). The bundle's tree equals the
  verified tree. `goldens/golden-v1.bundle`.
- B1 (URL-301) started on it as `b1-trial-1`.

**Impact baseline: from "every file" to a ranked shortlist** (agent)
- B1's impact baseline (computed with the jar pinned for that run) listed nearly every source file: common
  ticket words ("found", "status", "https") and a package-wide dependency hop matched everything, and routes
  ignored the controller's class-level `@RequestMapping` prefix. Precision against the files that change
  would have been meaningless. B1 keeps that report as recorded.
- Fixed for later runs: ticket metadata lines are ignored; terms found in more than 15% of files are dropped
  and the rest weighted by rarity; routes include the class-level prefix; a route named in the ticket
  scores its controller and, one hop down, the application classes that controller imports; candidates below
  35% of the best score are dropped, at most 10 plus a short per-class hop. On the golden base, URL-301 now
  yields 7 candidates including the defect site (`LinkService`), URL-303 10 centred on analytics. 238 tests pass.

**Scripted design rejection for unattended B3** (agent)
- The README promised "a human rejects the first design" in B3, but unattended (CI) runs approve everything.
  Added `--ci-reject NODE=reason`: the scripted CI approver rejects that node's first request (attempt 1) with
  the reason, signed by the CI key and labelled "scripted CI rejection (NOT HUMAN)"; later attempts are
  approved; keyed on the attempt so a restart decides the same way. The README now says which it is. Test:
  `RecordReplayTest.scriptedCiRejectionReworksTheDesignOnceAndIsLabelledNotHuman`.

**B1 trial 1: an unsatisfiable plan, escalated correctly** (agent)
- Requirements, design and the contract went well: the contract author's first contract had 4 of 9 tests
  passing on the buggy base (checks that unchanged behaviour stays unchanged); the self-check refused it, and
  the second version, which folds those checks into scenarios that also hit the expired link, failed 9/9 on
  the base and was frozen.
- The planner turned the ticket's "a failing test is committed before the fix" into a task of its own (I1:
  add a red test, change no code, "EXPECTED RED"). The task gate requires the task's tests to be green, so I1
  could not pass; after two retries the agent itself reported it blocked and the chain escalated. The scripted
  CI approver had approved that plan at H2; a person reviewing it might have caught it.
- Root cause is ours: reproduce-first is already enforced by the frozen contract (proven red on the base,
  committed before any task), and the planner prompt did not say so. `planner.v3.md`: as few tasks as the
  change needs (1 for a small fix), no task may end red, and the reproduce-first criterion is met by the
  contract. The operator (agent, disclosed) stopped trial 1 safely; trial 2 runs with planner v3.

**B1 trial 2: the quality gate's own time limit, misreported** (agent)
- Planner v3 worked: one task (I1, all five REQs). The contract self-check refused the first contract again (4 of
  9 passing on the base) and froze the second (8 tests, 0 passing on the base). I1 made the one-line fix
  (`LinkService.resolve` throws `LinkGoneException(EXPIRED)`) plus two new test files and modified no existing
  test. T1 passed: 441 tests, holdout 12/12 (its expiry test fails on the golden base). T2 found no security
  issues, and T3 found nothing blocking. Impact: the architect predicted `LinkService` only; the
  deterministic baseline listed 7 candidates, the defect site among them.
- T4 failed four times, each at exactly 15 min 01 s, with the feedback "quality gate (verify/static analysis)
  failed:" followed by nothing. Every T4 command shares the 15 min build limit, and verify plus
  single-threaded PIT on this codebase takes longer. Reproduced offline in the same hardened sandbox on the
  run's final workspace: `BUILD SUCCESS` in 15 min 09 s (verify about 1 min, PIT 14 min, 237 mutations, 94%
  killed). The god-service is part of why: most mutants sit in `LinkService`, and the HTTP tests kill them.
- The gate treated the timeout as a code failure, so rework sent the implementer back three times with empty
  feedback. The implementer said so each time ("the quality gate's failure message was empty") and changed
  only a javadoc character on a guess. Bounded rework then escalated. Cost: $4.47 over 14 agent sessions,
  1 h 20 min.
- Fix in `Gates`: a build that hits its limit is a TRANSIENT gate failure ("... timed out after N min (a gate
  time limit, not a code defect)"). The scheduler already retries a broken gate without reworking the code,
  then escalates with "gate could not run: ...". This applies to T0, T1, the N-1 check and T4; the task check
  inside the implementer tells the agent to look for a hanging test. T4 gets its own 40 min limit, and
  `gate.quality` records `timed_out` and `seconds`. Test:
  `SchedulerTest.aGateThatTimesOutIsRetriedThenEscalatedWithoutReworkingTheCode`. 240 tests pass, 1 skipped.
- The operator (agent; the CLI records it as human:<os-user>) stopped trial 2 at the T4 escalation
  (`resolve --stop`) and started b1-trial-3 with the fixed jar.

**B1 trial 3: SUCCEEDED, every node first time** (agent)
- Same ticket, base, planner v3; jar with the gate timeout fix. Every node passed on attempt 1, except T0, whose
  self-check again refused a first contract that partly passed on the buggy base (6 of 13) and froze the
  second (11 tests, all failing on the base with the bug's own symptom, 404 where 410 is expected).
- One task. One production file changed (`LinkService.resolve`), two new test files, no existing test edited.
  T1: 447 tests, holdout 12/12, contract all passing. T2: no findings. T3: nothing blocking.
  T4: PIT 94% (223/237), 21 min 10 s, inside the new 40 min limit (the old 15 min would have failed it again).
- Impact (`impact.score`): architect predicted 1 file, precision 1.0, recall 1.0; deterministic baseline 7
  candidates, precision 0.14, recall 1.0.
- Approvals by the scripted CI approver (NOT HUMAN); this run is not releasable as a person's decision.
- $3.60 over 9 agent sessions, 35 min. Anchored at seq 339 (signed git tag + DigiCert timestamp);
  `verify --anchors` OK.
- Frozen as the base for B2: `goldens/after-b1.bundle` (sha256 805ddf1d…, head 8d687bb), no legacy patch.

**B2 trial 1: a refactor cannot be reproduced first; contract mode added** (agent)
- B2 (URL-302, split the god-service, behaviour unchanged) started on `goldens/after-b1.bundle`. The
  test author wrote 18 black-box tests pinning current behaviour, all passing on the base, and warned in its
  own summary that the self-check would refuse them. It did ("18 of 18 tests already pass"). On the next two
  attempts the agent reported itself blocked ("a human decision is needed; retrying this role will give the
  same result"), and T0 escalated. Correct behaviour from the agent; the gap was ours.
- The self-check always required the contract to fail on the base. That is right for new behaviour and
  for a bug (A, B1, B3) and impossible for a behaviour-preserving change (B2, B4).
- Fix: tickets carry `constraints.contract: reproduce | characterization` (default reproduce; anything else
  is rejected). For characterization the self-check flips: every contract test must pass on the base, and
  failures go back to the author with the failing tests ("fix the test, not the code"). The test author's
  task names the mode; `test-author.v2.md` explains both. URL-302 and URL-304 are characterization
  tickets. docs/SCENARIOS.md says which way the contract points and what checks the structural goals.
  Tests: `TicketConstraintsTest` (mode parsing, self-check direction, the four B tickets). 243 tests pass, 1 skipped.
- The operator (agent; recorded as human:<os-user>) stopped trial 1 at the T0 escalation; trial 1 cost $3.40.
  b2-trial-2 runs on the same base with the fixed jar.

**B2 trial 2: the characterization contract worked; the plan asked an agent to run PIT** (agent)
- T0 passed first time in characterization mode: 27 tests, all passing on the base.
- The analyst turned AC-3 ("mutation score does not drop") into a REQ whose check is "PIT on the
  pre-refactor revision records a baseline", and the planner made that STEP 0 of I1. Agents have no PIT
  tool. Each time, the implementer finished the refactor (five focused services plus a delegate-only facade,
  463 tests green), then reported itself blocked on STEP 0 rather than invent a number. On the third
  attempt it said "please escalate rather than reset". Bounded retries escalated I1. Trial 2 cost $8.03,
  $3.28 of it on the third attempt, which could not succeed.
- Fix: the mutation rule is the orchestrator's. Tickets carry `constraints.mutation_score: {min_change: N}`
  (URL-302: 0, must not drop; URL-304: 10, AC-2's "rises by at least 10 points"). T4 then also runs PIT on
  the base revision once per run, records it as `gate.mutation_baseline` (reused on retries and after a
  restart), compares percentages (killed/total, so a different mutant count is fair), and records
  `gate.mutation_delta`. On failure, the feedback lists the surviving mutants (class:line, method,
  mutator), so rework knows which tests to write. The planner's and implementer's task text says T4 measures
  this and no task should ask for PIT. Tests: `TicketConstraintsTest` (PIT report parsing, percentage rule,
  ticket rules). 246 tests pass, 1 skipped.
- An agent that reports itself blocked on the attempt right after a block is now classed `BLOCKED` and
  escalated at once (a first block is still retried). See the entry below.
- The operator (agent; recorded as human:<os-user>) stopped trial 2 at the I1 escalation. b2-trial-3 runs with
  the fixed jar.

**Repeated "blocked" reports escalate at once** (agent)
- New failure kind `BLOCKED`: the executor uses it when an agent reports blocked and the previous attempt's
  feedback was also a block. The scheduler escalates it with "agent reported blocked on consecutive
  attempts: ...". A first block is still retried with feedback. That retry is worth it: in B1 trial 1 and
  B2 trial 2, a second attempt was the one that confirmed the block. docs/ARCHITECTURE.md's failure table
  now includes this and the gate-timeout row. Tests: `SchedulerTest.anAgentBlockedOnConsecutiveAttemptsEscalatesAtOnce`,
  `BlockedKindTest`. 248 tests pass, 1 skipped.

**Definition of Ready for questions with no safe default** (agent)
- Found while preparing C: with no `answers.yaml`, R3 applies each question's recommended default
  (disclosed as `answered_by: default_accepted`). A person approving H1 without answering is choosing that.
  But the scripted CI approver approved H1 too, so an unattended C run would have built from guesses.
  That contradicts docs/SCENARIOS.md ("refuses to start work from a guess").
- `analyst.v2.md`: each question carries `default_safe`. It is false when the answer is the requester's
  decision (purpose, scope, who it serves, trade-offs); a ticket with no acceptance criteria always has one.
- With such a question unanswered, the scripted approver abstains at H1. It records
  `approval.scripted_abstained` (NOT HUMAN) once; the request waits and, at its deadline, expires into a
  safe stop on the next `marshal run`. R3 itself refuses in both modes with a POLICY failure, so a person
  approving H1 without answering also escalates rather than guessing. Questions with a safe default
  behave as before.
- `marshal run --approval-ttl` (default P3D) sets the request deadline, so the no-answers C trial can show
  the expiry in minutes.
- Tests: `RecordReplayTest.aDecisionReservedForAPersonIsNotScriptedAndExpiresIntoASafeStop`,
  `TicketConstraintsTest.questionsWithoutASafeDefaultAreListed`. 250 tests pass, 1 skipped.

**B3 preparation** (agent)
- URL-303 now declares `feature_flag: shortlink.features.campaigns` in its constraints. AC-3 said it, but
  only the declared constraint is enforced by the release gate.
- External-change fixture `brownfield/external/colleague-restore-click-index.patch`: a colleague restores the
  click (code, clicked_at) index that the legacy patch dropped, as `V5_1__…` with CREATE INDEX CONCURRENTLY.
  It sorts before any V6 the run adds, so the two don't collide. Checked in the hardened sandbox on
  `goldens/after-b1.bundle`: Flyway reaches 5.1, 435 tests pass. The fixture is agent-authored, and the
  colleague is a stand-in.
- `tools/inject-external.sh`: for unattended trials, it waits until a named node starts, then records the
  change with `marshal external`. The run applies it at its next safe point and re-plans on the context key.

**C no-answers trial 1: the analyst asked, but R2 had no path for "questions only"** (agent)
- On after-b1, R1 (analyst.v2) found URL-201 too vague for any REQ. It wrote `reqs: []` and five questions,
  all `default_safe: false`: scope and done, what "safer" means, existing links, which metrics and for
  whom, and custom-domain ownership, TLS and routing. It reported blocked, since R2 rejects a spec with no
  REQs. The second identical block was classed BLOCKED and escalated at once. That is the new kind's first
  live use, and it saved an attempt. Cost: $0.38.
- The analyst also noted that spec/ "still held URL-301 content": `marshal golden` froze B1's per-ticket
  working files into the next base.
- Fixes:
  - `analyst.v3.md`: a ticket too vague for REQs gets `reqs: []` plus questions and finishes done (asking
    is the deliverable); overwrite earlier tickets' spec files.
  - R2 accepts an empty REQ list only when the ticket has no acceptance criteria and questions with no
    safe default are pending. After answers, R3's spec must have REQs.
  - `marshal golden` removes spec/, plan/ and review/ in its own disclosed commit; this is a no-op on
    golden-v1, whose legacy patch already removed them.
- B2 trial 3 still runs on after-b1 as frozen; its analyst overwrote the leftovers (as trial 2's did). The
  operator (agent; recorded as human:<os-user>) stopped c-noanswers-1 at R1; C re-runs on the next base.

**B2 trial 3: SUCCEEDED, every node first time** (agent)
- URL-302 on after-b1, with the characterization contract and the T4 mutation rule. Every node passed on
  attempt 1.
- T0: 27 characterization tests, all passing on the base. I1: five focused services behind a delegate-only
  `LinkService` facade. T1: 546 tests, holdout 12/12, contract green. T2: no findings. T3: nothing blocking.
- T4: PIT 94.1% on the base (223/237), 94.3% on the change (231/245), so the no-drop rule passed;
  27 min 12 s for both measurements, inside the 40 min limit.
- Checked independently by the operator (agent) on the frozen output: the largest domain class is 242
  lines (AC-1 says at most 250), no test file that existed at the base was modified, and 8 test files were
  added.
- Impact: the architect predicted 7 files, precision 1.0, recall 1.0. The deterministic baseline predicted 0:
  the ticket names `LinkService`, but the name appears in more than 15% of files and was dropped as "not
  distinctive". Fixed for later runs: a class the ticket names outright (a CamelCase identifier matching a
  source file) scores like a named route, and its importers come in through the existing hop. Test:
  `ImpactBaselineTest.aClassNamedInTheTicketIsACandidateEvenWhenItsNameIsEverywhere`. 251 tests pass, 1 skipped.
- Approvals by the scripted CI approver (NOT HUMAN). Anchored at seq 393; `verify --anchors` OK.
- Frozen as `goldens/after-b2.bundle` (sha256 139ec553…, head 347da65), the first base frozen with the
  working-file cleanup commit.

**B3 trial 1 started** (agent)
- URL-303 on after-b2, with `--ci-reject "H2=..."`: the scripted CI approver rejects the first design (NOT
  HUMAN), asking DESIGN.md to show the migration is N-1 compatible and how the stats query uses an index.
- `tools/inject-external.sh` records the colleague's index change once I1 starts (actor
  "colleague:data-team (fixture)", CTX:upstream).
- In parallel: c-noanswers-2 on after-b2, with analyst v3 and a 10 min approval deadline.

**B3 trial 1: the analyst caught a defect in our ticket fixture** (agent)
- URL-303's AC-4 named "the click-export consumer contract", but the org fixtures ship only
  `StatsConsumerContractTest` (owned by marketing-dashboards). The analyst asked which was meant (Q1) and marked
  it default_safe: false, since it is the requester's call. The scripted approver abstained at H1, as
  designed. Its other four questions (empty campaign, links shape, field absent when the flag is off, case
  sensitivity) were marked safe with conventional defaults.
- The defect was ours, so we fixed the fixture rather than answer for the requester: AC-4 now names
  StatsConsumerContractTest. The operator (agent; recorded as human:<os-user>) stopped trial 1 safely and killed
  its waiting injector before the change was recorded. Cost: $0.29.

**C no-answers trial 2: waits, abstains, then a safe stop** (agent)
- On after-b2 with analyst v3: R1 finished with 0 REQs and 4 questions, all default_safe: false (scope and
  order of the three goals; what "safer" means; what "perform" adds beyond /stats; custom-domain tier,
  ownership proof and code scoping). R2 accepted the question-only spec, and H1 was requested. The
  scripted approver recorded `approval.scripted_abstained` (NOT HUMAN). The process exited
  AWAITING_HUMAN; the deadline (10 min) and the restart are below.

**Fixture and prompt fixes found while preparing B4** (agent)
- B4's two premises were gone before it ran:
  - B1's final writer (writer.v1 asks for a complete "Configuration (every property)" section)
    corrected the legacy stale README in a ticket that had nothing to do with it. The plan's bounded
    boy-scout rule says unrelated problems become tickets, not drive-by fixes.
  - URL-304's "+10 points" mutation target was unreachable: the legacy patch deleted domain unit tests,
    but HTTP tests still kill most mutants, so the base already scores 94%.
- Fixes:
  - `writer.v2.md`: in an existing codebase, edit only what this ticket's change, or the ticket itself,
    covers; other stale content goes to `propose_ticket`, which the writer role now has.
  - URL-304 AC-2 is now "rises by at least 2 points, with new tests that kill surviving mutants; equivalent
    mutants listed with a reason in src/test/resources/equivalent-mutants.md" (`min_change: 2`). The list
    lives under src/ because the implementer can write only there; docs/ would have been another task no
    agent can do.
  - URL-303 also freezes `src/test/java/app/shortlink/consumer/**` (the other teams' tests), as AC-4
    now says.
- B1-B3 artifacts so far ran with writer v1, so the B chain will be re-run end to end on one jar once B3
  works, as the clean set of trials.
- c-noanswers-2 continued: after the 10 min deadline the operator re-ran `marshal run` (a restart during the
  wait). The desk folded `engine.ApprovalExpired`, and the run ended STOPPED_SAFE, "approval timed out at H1
  (fail closed)". Total cost: $0.12, one analyst session. This is the C safe-stop path end to end.
- The log showed one wrong line: a `cmd.RequestApproval` for H1 after the expiry. On resume, the
  orchestrator computed the in-flight commands before folding events that arrived while no loop ran.
  It now folds first. No request was opened, but an audit trail should not show one. The test's new
  assertion fails on the old ordering and passes on the new. 251 tests pass, 1 skipped.

**B3 trial 2: four orchestrator defects found by the first full brownfield feature run** (agent)
- What worked:
  - The scripted CI rejection at H2 (NOT HUMAN) sent D1 back once; D2 replanned to two tasks.
  - T0's contract self-check refused 7 of 35 tests passing on the base, then froze 35 that fail there.
  - The colleague's index change was recorded when I1 started and applied at the next safe point
    (`external.change.applied`). The replan reused everything already done and invalidated nothing
    still pending.
  - T1: 633 tests, holdout 12/12. T2: no findings.
  - Agents filed 8 ticket proposals instead of making drive-by fixes: the dropped click index, a spec
    conflict between REQ-009 and REQ-003, 500 instead of 503 on a lost DB transaction, and a reproduced
    Flyway hazard (CREATE INDEX CONCURRENTLY waits forever under Flyway's default transactional lock;
    this app turns that lock off).
- Defects, all ours:
  1. The N-1 gate checked out the base with `git checkout base -- .`, which leaves files added since the
     base. The change's new tests then failed to compile against the old code, 0 tests ran, and the
     feedback was empty. Offline, with a clean base checkout plus the change's migrations, the previous
     version passes 534 tests on the new schema: the change was N-1 compatible all along. Fixed with
     `checkout -f --detach base` + `clean -fdx`. A build failure of the previous version is now TRANSIENT
     ("a gate problem, not the change") with the compile errors.
  2. Blind rework did damage. With empty N-1 feedback the implementer guessed: it deleted the colleague's
     merged migration (attempt 2), then its own index migration (attempt 4), and spent $15.76 overall
     with four rounds of I2. Paths an external change touched are now denied to agents for the rest of
     the run (gateway), and T2 flags any final diff that edits or reverts them. They are recorded as
     `paths` on `external.change.applied`.
  3. The rejection reason never reached the reworked node. The desk read `payload.reason`, but the
     reason is inside the signed payload, so D1 got "Rejected by ci@marshal.invalid: rejected" and said
     so. This affected rejections by a person too. Fixed; `RecordReplayTest` now asserts the reason
     reaches D1's retry.
  4. T3 attempts that rework cancelled were recorded as `PROVIDER_ERROR` (the killed CLI wrote no
     result). The scheduler ignored them as stale, but the log and metrics showed provider errors that
     never happened. New outcome `CANCELLED`.
- 251 tests pass, 1 skipped. The operator (agent; recorded as human:<os-user>) stopped trial 2 at the T4
  escalation. b3-trial-3 runs with the fixed jar.

**B3 trial 3: every earlier fix held; escalated on a plan that predates the upstream change** (agent)
- Fixes from trial 2 confirmed:
  - The scripted H2 rejection reason reached D1 in full. The architect answered it in ADR 0012: restore an
    index on click (code, clicked_at) for the campaign stats query (V8).
  - T0 attempt 1 was refused (3 of 22 passing on the base). Attempts 2 and 3 froze contracts that fail
    completely on the base.
  - The colleague's V5_1 was applied after I1 (`paths` recorded).
  - N-1 gate: 534 tests passed on the new schema.
  - T1: 623 tests, holdout 12/12. T2: no findings, so nothing touched V5_1.
  - T4: PIT 94% (2012 s, inside the 40 min limit).
- What went wrong:
  - The colleague restored the same index that our approved design adds, and neither knew of the other:
    a real merge collision.
  - The replan correctly invalidated nothing, since only verifiers declare CTX:upstream and none had run.
  - I2 attempt 1 noticed the duplicate and proposed a ticket, but kept V8 because the plan and ADR 0012
    said so.
  - The reviewer's F1 blocked on the duplicate and put the fault in V5_1, the colleague's file.
  - I2 attempts 2 and 3 tried to delete V5_1, were denied (protected path, the trial 2 fix), refused to
    work around it, and escalated with BLOCKED. The safety held. The guidance to a person was wrong,
    though: it asked for an already-applied, merged migration to be deleted. The right fix was to drop
    our own unreleased V8.
- Fix: implementer, reviewer and W2 tasks now carry an "Upstream changed during this run" note listing
  each applied external change (actor, summary, commit, files).
  - Implementers must adapt this change's own unreleased files, even against the plan or an ADR, and
    must disclose the departure and propose a design-record ticket.
  - Reviewers must place a conflict finding in this change's own files.
  - The writer must describe the code as merged.
  - `UpstreamNoteTest`. 253 tests pass, 1 skipped. Cost $13.21.
- Considered instead: a graph v3 in which an external change overlapping the design's impact invalidates
  D1/D2 and requires a new H2 approval. That is heavier but keeps every departure under a signed design.
  It is open for Will: the current fix lets an implementer depart from an approved ADR when the departure
  only removes its own duplicate, and discloses it to the reviewer and at H3.

**B3 trial 4: SUCCEEDED; the upstream note worked; one RR false positive** (agent)
- The upstream note worked as intended:
  - The reviewer placed F1 (duplicate index) in this change's V8, not the colleague's V5_1.
  - I2 attempt 2 deleted its own unreleased V8, left V5_1 untouched, and disclosed the departure from the
    plan and ADR 0012.
  - The reviewer's next pass found F4: a lost DB connection on the campaign stats route answered 500,
    against the 503 that openapi promises. I2 attempt 3 fixed it.
  - The stale ADR and design text about V8 stayed advisory (F5). The writer's W2 described the code as
    merged.
- Gate results:
  - N-1: 534 tests on the new schema. T1: 657 tests, holdout 12/12. T2: no findings, and V5_1 was not
    edited.
  - T4 PIT: 94% (249/263), taking 2036–2085 s of the 2400 s limit, so the T4 limit is now 60 min.
  - Impact: the architect predicted 25/26 files (precision 0.96, recall 0.96). The deterministic baseline
    predicted 0.
- RR escalated, POLICY "destructive migration detected". The cause was the comment in V7
  ("A failed build leaves an INVALID index: DROP INDEX CONCURRENTLY ..."). RR's check did not strip comments
  and also scanned files from the external change.
  - Fix: `Gates.destructiveStatements` strips comments and names each statement in the feedback. Files from
    an external change are skipped (T2 already holds them unedited). The migration lint already stripped
    comments; RR now matches it. `ReleaseChecksTest` (+2). 255 tests pass, 1 skipped.
- Operator action, disclosed: the agent operator ran `marshal resolve --run b3-trial-4 --node RR --retry`.
  The log records it as human:<os-user> (see the note text). It then resumed the run with the fixed jar. The
  original jar is kept as runs/b3-trial-4/marshal.jar.1eb15cbd.
  - RR passed, H3 was CI-signed (NOT HUMAN, non-releasable), the run SUCCEEDED, and it was anchored at
    seq 878 with verify OK.
  - Under the CI profile the scripted key satisfies the PLATFORM_APPROVER requirement by design. The
    evidence marks it as non-releasable.
- Cost $15.52, 3041 agent-seconds. Frozen as goldens/after-b3.bundle (sha256 ce770240…, head 14f94cc).
  B4 trial 1 runs on it. In parallel, chain c1 (B1 to B4 on one jar, runs/chain-c1.jar) is the clean run
  of record.

**B4 trial 1: escalated at T2 on a gate defect; the agent behaved correctly** (agent)
- What worked:
  - T0's characterization contract had 30 tests, all passing on the base.
  - I1 and I2 changed only src/test (src/main stayed frozen). T1 ran 807–811 tests, holdout 12/12.
  - T4 mutation rule: the base was 94.7% (249/263) and the change reached 97.3%, against a required +2
    points. The ticket's equivalent-mutants list names the 7 survivors.
- Defect 1:
  - T2 classed every file under src/test/resources as build/test configuration needing approval
    (CHG-01/02). That included `src/test/resources/equivalent-mutants.md`, which URL-304 AC-2 requires
    (I chose that path when I fixed the ticket overnight).
  - The implementer reported blocked each round and refused to delete the file, since the frozen
    contract requires it. That was correct.
  - Fix: Markdown and plain-text documentation beside the tests is not configuration
    (`Gates.buildConfigChanges`).
- Defect 2:
  - An approval-only finding went to rework four times (I2 ran 7 attempts, $19.35 in total), although
    no code change can grant an approval.
  - Fix: when every T2 finding is approval-only, T2 fails with POLICY. A gate that fails with POLICY
    escalates at once: "needs a human approval (rework cannot clear it)". Mixed findings still go to
    rework.
- Tests: `SchedulerTest` +1 (the new test fails on the old code), `ReleaseChecksTest` +1. 257 pass,
  1 skipped.
- Operator actions, disclosed:
  1. `marshal resolve --run b4-trial-1 --node T2 --retry` (recorded as human:<os-user>) and a resume with the
     fixed jar. The old jar is kept beside it.
  2. Chain c1 pinned its jar before this fix: B1, B2 and B3 run on runs/chain-c1.jar (sha 371564af…).
     I put the fixed jar (sha acdc2a35…, which also marks the impact score not applicable when no production file changed) at runs/b4-c1/marshal.jar before the chain reached B4.
     run-chain.sh keeps an existing per-run jar, so c1's B4 runs with both T2 fixes. Chain c1 therefore
     uses two jars, and the only difference is these two T2 fixes.
- After the T2 retry, B4 trial 1 SUCCEEDED:
  - T2 found nothing. J had 3 advisory findings, the main one a stale README status note, which W2
    fixed.
  - RR rated the risk low; the change record lists only src/test, docs and README. H3 was CI-signed
    (NOT HUMAN).
  - Anchored at seq 860, verify OK. Frozen as goldens/after-b4.bundle (sha256 18f62cfa…).
  - Cost $19.79 in total, most of it from the rework loop that is now fixed.
- The impact score is now recorded as `not_applicable` when no src/main file changed. B4's 0/0 read as
  "recall 0.0".

**Chain c1: B1, B2, B3 SUCCEEDED with no operator action; B4 escalated on a plan rule; two orchestrator defects** (agent)

| Phase | Result | Cost | Tests / holdout | Mutation | Architect impact P/R | Deterministic baseline P/R |
|---|---|---|---|---|---|---|
| B1 b1-c1 | SUCCEEDED | $3.14 | 438 / 12 of 12 | — | 1.00 / 1.00 (1 file) | 0.14 / 1.00 |
| B2 b2-c1 | SUCCEEDED | $4.92 | 547 / 12 of 12 | 94.1% → 94.3% (rule: no drop) | 1.00 / 1.00 (6) | 0.20 / 0.17* |
| B3 b3-c1 | SUCCEEDED | $14.11 | 653 / 12 of 12 | 94% | 0.96 / 0.96 (27) | 0.20 / 0.07* |

*Correction, 2026-12-07:* B1's cost in this table ($3.14) is lower than the event log gives for `b1-c1`
($3.61, nine agent sessions; `docs/METRICS.md`). The log is the source; the README uses $3.61.

- B3 c1 details:
  - The scripted H2 rejection reached D1. The colleague's V5_1 was applied mid-run.
  - The implementer used V5_1's index from the first attempt and never planned to ship a V8.
  - The reviewer proved the 500-vs-503 bug again (as in trial 4), and it was fixed in one round.
  - N-1: 535 tests. T4 took 1242–1270 s.
- Defect 1, impact baseline (*): the B2/B3 baseline was never computed in any chain or trial after B1.
  - `writeImpactBaseline` skipped when docs/design/IMPACT-BASELINE.md existed, and every golden after B1
    carries B1's file. The score used an empty prediction (0/0).
  - Fix: the check is keyed on this run's `impact.baseline` event.
  - The starred figures were recomputed offline: `ImpactBaseline.analyse` on each phase's real base
    (goldens/chain-c1-after-b1 and -after-b2), scored against that run's actual src/main diff. They match
    what the run would have recorded.
  - Earlier BUILD-LOG lines that say the baseline "predicted 0" for B2/B3 trials are this bug, not a weak
    baseline.
- Defect 2, plan rule: b4-c1 escalated at I1, and the safety held.
  - The planner had to put every REQ in an implementer task, so it planned a README-only task.
    Implementers may write only src/** (AUT-02). The implementer was denied twice, did not work around
    it, and reported blocked; it escalated at once (BLOCKED kind).
  - Fix: planner.v4 adds `writer_reqs`, REQs that only documentation can meet, owned by W2. The
    orchestrator's coverage check counts them, and W2's task lists them.
  - `PlanCoverageTest` (3 tests). 260 tests pass, 1 skipped.
- b4-c1 is left escalated as evidence ($3.91). b4-c1-r2 re-runs B4 from goldens/chain-c1-after-b3.bundle
  with the writer_reqs fix (jar sha 877d1be6…).
  - That jar predates the baseline fix, which does not matter for B4: no src/main change, so impact is
    not applicable.
  - No operator action was taken on any c1 run.

### B4 c1-r2 and chain c1 complete (2026-12-04)

- b4-c1-r2 SUCCEEDED with every node on its first attempt: $7.73, 844 tests, holdout 12 of 12.
  - Plan: two test-only implementer tasks. REQ-001..003 (the README Configuration table) were
    `writer_reqs`; W1 fixed the table and W2 confirmed it against the merged code.
  - src/main, pom.xml and api/openapi.yaml are byte-identical to the base (checked with `git diff`).
  - Mutation (T4): 94.8% → 97.0%, on the same 270 mutations; the ticket's minimum is +2 points.
  - Impact: not applicable (no production files changed).
  - Anchored (tag marshal/b4-c1-r2/441 plus a DigiCert timestamp); `verify --anchors` OK.
  - Frozen as goldens/chain-c1-final.bundle (sha 8fcd64ec…).
- Chain c1 is the shipped Scenario B evidence: evidence/scenario-b/{b1-c1,b2-c1,b3-c1,b4-c1-r2}.html.
  - No operator action on any c1 run. Every approval is the CI scripted approver (NOT HUMAN).
  - B3's H2 rejection is the scripted `--ci-reject`.
  - The B4 phase is the re-run (r2), on a jar that differs from B1–B3's by the writer_reqs fix and the B4 fixes listed above (three jars in
    the chain: 371564af, acdc2a35, 877d1be6).
    b4-c1 is kept, escalated, as evidence.
- Defect 3, design history (found by the B4 reviewer, advisory F1, not fixed):
  - docs/design/DESIGN.md is one per-change document; every architect rewrites it.
  - B3's writer cited it in the README for the campaign rollout and rollback rules. B4's rewrite removed
    that text, so README.md lines ~455 and ~621 now point at guidance that no longer exists.
  - Proposed fix:
    - writer.v3: never cite DESIGN.md from the README; cite ADRs, a runbook or the code;
    - architect.v3: operational guidance that outlives the change goes in an ADR or docs/runbook/;
    - the golden step archives each ticket's DESIGN.md to docs/design/history/<ticket>.md.
  - Not applied to the recorded chain: it changes two prompts (owner review) and needs a full chain re-run
    (~3 h, ~$30) to show the fix. Applied afterwards in the orchestrator: release readiness archives the
    design as `docs/design/history/<ticket>.md` (`Gates.java`), as `c-1` shows; the shipped `product/` README
    predates it and still cites DESIGN.md.

### Brownfield baseline: comparison rule, written before the runs (2026-12-04)

- Question: on brownfield work with constraints (B3, B4), does one agent with no graph match chain c1's
  outcome?
- Same as the c1 phase:
  - golden base, ticket, frozen contract (copied from b3-c1 / b4-c1-r2), hidden holdout;
  - ticket constraints, enforced by the same gateway (e.g. src/main frozen for B4);
  - tools, sandbox, model (claude-opus-5-5) and gates.
- Different:
  - one session (role `solo`: may write src/main, src/test, README.md and docs/);
  - prompt implementer-baseline.v2.md (v1 plus "existing codebase: read README, CONVENTIONS, HOUSE-RULES,
    CODEOWNERS first");
  - no spec, design, plan, review or approvals; the gates measure only and never send work back;
  - graph baseline.v2 (baseline.v1 plus CTX:upstream on the gates, so an external change is measured on
    the merged result).
- B3's colleague change is injected when BASE starts, as in c1 (where it was injected when I1 started).
  - It is applied at the next safe point, which for one session is after the session ends.
  - So the baseline cannot see it while it works. That is a property of the single-session approach; it is
    reported as such and not adjusted for.
  - B3's scripted design rejection has no counterpart (there is no design stage).
- Measured:
  - T1: contract and holdout. T2: security, ticket constraints, external-change paths untouched.
    T4: mutation score; B4 needs +2 points.
  - B4 also: src/main byte-identical to the base; README Configuration table correct against
    application.yml (REQ-001..003), checked offline by the same method as c1's output.
  - B3 also: flag off by default; whether the merged result still builds and migrates with V5_1; and c1's
    reviewer-proven defect (500 vs 503), checked against the baseline's code.
- Rule (as in Scenario A):
  - If the baseline matches on these at lower cost, that is reported plainly, and the graph's value is
    stated as governance and recoverability, not capability.
  - One run per phase; illustrative.
- Code added: role `solo` (PathPolicy, Gateway), graph/baseline.v2.yaml, prompts/implementer-baseline.v2.md,
  tools/run-baseline-b.sh, and a PathPolicyTest case. 261 tests pass, 1 skipped. Jar sha 60c9232e….

### Brownfield baseline: results (2026-12-04), judged by the rule written before the runs

| | B3 chain c1 | B3 single agent | B4 chain c1 (r2) | B4 single agent |
|---|---|---|---|---|
| Outcome | released | gates pass | released | escalated at T4 |
| Tests / holdout | 653 / 12 of 12 | 615 / 12 of 12 | 844 / 12 of 12 | 713 / 12 of 12 |
| N-1 (previous app on new schema) | pass | pass | – | – |
| Constraints (T2) | clean | clean | clean | clean |
| Mutation | 94% | 94% | 94.8% → 97.0% (+2.2) | 94.8% → 96.7% (+1.9, ticket needs +2) |
| Reviewer-proven defect (503 in a DB outage) | proven, fixed | present (500) | – | – |
| README Configuration table vs application.yml | – | – | correct | correct |
| Cost | $14.11 | $2.42 | $7.73 | $2.53 |

- B3 single agent:
  - The colleague's V5_1 was applied after the session ended. The gates re-ran on the merged result
    (re-plan invalidated T1, T2 and T4) and passed.
  - V5 and V5_1 were left untouched.
  - It added no index on `click`. The ticket does not require one; c1's index work came from the scripted
    design rejection. Its stats query is indexed only because V5_1 happens to restore click_code_time_idx.
  - Cross-check: c1's reviewer test, with only class names changed, fails on the baseline (500 instead of
    503) and passes on c1's code. Evidence: evidence/scenario-b/cross-check/.
- B4 single agent:
  - The README table matches c1's: same values and same corrections. The ledger was written. src/main is
    unchanged (the gateway denied it to both arms).
  - It missed AC-2 by 0.1 point. The run is left AWAITING_HUMAN as measured; no operator action.
- Honest reading:
  - The pre-run hypothesis was that a single agent would break brownfield constraints. That could not happen
    here: the constraints are enforced by the gateway and gates that both arms share, not by the graph. The
    single agent stayed in bounds because the platform kept it there.
  - On gate outcomes the single agent nearly matches at 1/3 to 1/6 of the cost. The graph's measurable
    additions are:
    - B3: a defect, invisible to every gate, proven by the review and fixed;
    - B4: a ticket threshold met rather than missed by 0.1 point;
    - both: spec, design, plan, signed approvals and the record.
  - Same conclusion as Scenario A: value as governance and defect discovery, not raw capability. n=1 per arm.

### Scenario C answered and signed by a person: c-1 (2026-12-08)

- Run with the then-current jar (`c75670f4`) and `APPROVALS=HUMAN` on `goldens/after-b2.bundle`. Every signature
  and operator decision in the log is `human:owner@marshal.invalid`, made by Will in his own terminal with
  his own key. The agent ran no signing, approval or operator command in this run.
- What the agent did (*agent*): wrote the blank `answers.yaml` and, on request, showed a fictional filled-in
  sample for its structure; Will wrote the answers and made each scoping call. The agent drafted, at Will's
  request, the wording of the H2 rejection, both contract amendments and the escalation notes; Will reviewed
  and signed each. After the run: anchored it with the run's CI key as a witness (not an approval), verified
  it, and wrote these docs.
- Timeline (Central time): H1 signed 09:25. H2 rejected 09:50 ("all dates in the stats response are UTC");
  the architect could not add a requirement to the spec, said so, and put it in an ADR, the OpenAPI document
  and the plan's tests (LIMITATIONS 23); H2 approved 10:03. 10:07 the implementer escalated a dispute rather
  than edit a frozen URL-302 test whose exact key set the new field contradicts; Will signed an amendment
  adding `dailyClicks` to it and resolved the escalation at 10:20.
- Then seven rounds of T4 (and with it T1) failing `mvn verify` with empty feedback (finding 13); the
  implementer re-ran blind six times. T4 escalated four times on its rework limit, but each time T1's
  failure sent the implementer back first and the re-run reset T4, so the run kept working without a
  person's decision on those escalations (LIMITATIONS 26). The agent's amendment
  had broken Spotless formatting; the 256 KB output cap hid the error (LIMITATIONS 25). The agent found it by
  replaying the build in a copy of the sandbox, produced a correctly formatted second amendment with
  `spotless:apply`, and confirmed a full `mvn verify` passed on the run's latest code before Will signed it
  (13:25) and resolved T1 and T4. Lesson recorded: run the formatter on any amendment before it is signed.
- Meanwhile the reviewer proved two privacy defects with failing tests (an IP-address Referer stored for new
  clicks; one stored by the previous release returned to owners); the implementer fixed both.
- 13:57 Will signed the release, accepting four advisory findings as follow-up tickets (stats window upper
  bound, path prefix, top-referrer limit, and whether old IP rows must be deleted), with two stray scratch files noted
  for removal in a follow-up.
- Result: SUCCEEDED; 598 tests, holdout 12 of 12, mutation 94%, $10.59 list price, 5h 00m wall clock of which
  1h 29m machine time. Anchored (git tag and RFC 3161 timestamp); `verify` OK.
- docs/METRICS.md regenerated with c-1 added, using jar `60c9232e` so the earlier rows are unchanged.

### Adversarial review of the whole submission, and fixes (2026-12-08, *agent*)

- Five independent reviewers (Claude Code sub-agents, each given only the brief and the publish-ready files):
  a hiring-panel cold read, a claims-versus-evidence audit, a fresh-machine run, a controls and code review,
  and an integrity and privacy review.
- Fixed in code, with tests (the shipped jar; every recorded run used an earlier one):
  - the patch-filter bypass (finding 15);
  - Java Unicode escapes that hide code in a comment are refused (`ContentPolicyTest`);
  - a compensation error is recorded as `CompensationFailed` instead of leaving the run hanging;
  - the demo's gate prompt fails closed: a blank line or "no" no longer approves (`DemoAnswerTest`); quitting
    the demo is a normal exit;
  - the sandbox keeps the start and end of long text output (`CaptureTest`, LIMITATIONS 25).
- Disclosed, not fixed: holdout read-out through failure messages (LIMITATIONS 6), operator commands verified
  only by the CLI and timestamp tokens stored locally (5), an escalation overtaken by rework (26), and the
  smaller gaps in 27.
- Corrected in the docs: run and rollback counts, c-1's question count and reviewer findings, the cost range,
  which graph each scenario ran on, which jar computed the metrics, and two over-strong claims (a third party
  holding the timestamp; operator commands re-verified by the orchestrator).
- The doc lint's owner-specific word list moved out of the repository into a git-ignored file, because the
  test that guards against personal references was itself publishing them.
- Orchestrator sources reformatted with Spotless (formatting only).
