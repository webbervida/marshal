# Limitations

Every known weakness, in one of three buckets. Format: weakness → why accepted → what production would
do → what would make us revisit.

## A. Out of scope, by choice

- **Deployment, environment promotion, real cloud.** The pipeline ends at a signed release candidate.
  → Production: the firm's CD pipeline consumes the change record and the signed candidate.
- **A production workflow engine.** → Temporal or the firm's engine (ADR-001 maps the concepts).
- **Real Jira, ServiceNow, SSO and CODEOWNERS integration.** Tickets are files behind a small adapter.
  → A Jira REST adapter and the firm's identity provider.
- **A multi-vendor model gateway.** One vendor, pinned models. → The firm's approved model gateway.
- **A web UI.** Evidence is a single offline HTML file plus the CLI.
- **Write-once (WORM) storage and a records-retention schedule.** The log is tamper-evident, not a records system.
- **The shortener's SSO, abuse-team integration and privacy impact assessment.**

## B. Known limitations, accepted

1. **A hand-rolled engine.** Kept small so every transition is visible and testable in a review.
   → Production would run on Temporal or the firm's engine. Revisit: any need for multi-host scheduling.
2. **One person operates every role.** Separation of duties is an enforced *mechanism*, not an achieved
   control: no code path lets an agent sign; approvals and operator commands (stop, resume, resolve an
   escalation) are signed with a registered key, and the log attributes each to the principal and role of
   that key. In this project one person holds the human role, so the mechanism cannot show two people
   checking each other. → Distinct principals per role. Revisit: a second reviewer is available.
3. **Small n.** There is one clean run per scenario arm; the earlier trials of each ticket ran on earlier
   builds of the orchestrator and are a development history, not repeats (all 28 are in docs/METRICS.md).
   Comparisons with the single-agent baseline are paired case studies, shown with their n and without
   confidence intervals. → Repeated runs per arm on one build before relying on any rate or ranking.
   Revisit: before quoting any number as a forecast.
4. **Replay proves orchestration, not model capability.** `make demo` replays recorded agent and gate
   outcomes; capability evidence comes only from the live runs, which are labelled as such.
5. **Integrity holds up to the last external anchor, and the database is trusted in between.** Someone with
   write access to the database can append events directly, including an engine event that passes a gate or
   stops a run without a signed decision behind it; the orchestrator trusts its own log, and the hash chain
   alone does not stop this. In this demo the application also connects as the database's owner, which could
   disable the append-only trigger. The verifier reports how many events follow the last anchor, and
   `verify --anchors` fails when no anchor is authenticated; the git tags are local by default, and the RFC 3161
   token, though issued by a public timestamp authority, is stored locally next to them, so deleting the later
   tags and tokens rolls protection back to an earlier anchor without `verify` failing (only the unprotected
   tail it reports grows). Approvals submitted through the CLI are a different matter: each is re-verified
   against the run's own trust set before it counts. Operator commands (stop, resume, resolve) are verified by
   the CLI before they are recorded, not again by the orchestrator. → Anchor every approval and run end
   to an external, independently operated store; an insert-only application role; have the orchestrator
   accept a gate or operator event only with a verified signed decision behind it.
6. **Containers are not a VM boundary; prompt injection is contained, not prevented.** Agents have no
   network, no credentials and only typed tools, which bounds the blast radius but does not make it small.
   An adversarial review (2026-12-07) found the remaining channels, and these stay open:
   - the build and test tools run the agent's own code inside the sandbox; what it writes reaches the main
     workspace only through the role's path rules, but at the acceptance gate the agent's tests run in the
     same JVM as the frozen contract and the hidden holdout, so a test could in principle tamper with state
     the holdout then reads (not demonstrated);
   - the gateway's `<file>` wrapper is not escaped and search output is not wrapped, so file text can pose as
     the end of a file;
   - the planner's task text and reviewer findings are placed in the implementer's prompt, and a reviewer's
     failing test acts as a requirement the implementer must meet for up to two rounds without being tied to a
     requirement id (only the person at H3 sees it);
   - the documentation agent can rewrite `docs/design/impact.yaml` before the impact score is computed;
   - a test can read the hidden holdout's source and print it in a failure message, and non-holdout failure
     messages reach the implementer as feedback (about 5 KB per round), so the holdout could leak over a few
     rounds (found by a second review, 2026-12-08; not seen in a run);
   - the product's Error Prone checks warn but do not fail the build.
   Closed by the first review: the implementer can no longer edit the reviewer's tests, the documentation agent
   can no longer edit the design or ADRs, the ADRs are now in the H2 packet, invisible and control characters
   are refused, another team's change description is quoted as data, and the helper scripts print only
   Marshal's own comments with control characters removed.
   Closed by the second review (2026-12-08), after every recorded run: code the build ran could set an
   external diff driver in the attempt's git configuration and so write any patch, including deleting the
   reviewer's proof tests or editing `pom.xml`; it was reproduced against the build the runs used. The
   orchestrator now resets that configuration, disables external diff and textconv, and checks every path in
   the patch again in Java (`PatchScopeTest`). The same review closed Java Unicode escapes that hide code in a
   comment, and a compensation error that left the run hanging silently.
   → gVisor or Firecracker; holdout tests in their own JVM, with their source unreadable by agent tests; an escaped, nonce-delimited wrapper; reviewer
   findings tied to requirement ids; an injection test corpus with a measured hijack rate.
7. **The brownfield setting is staged.** One service, a disclosed legacy patch, simulated "other teams".
8. **The scaffold is seeded and disclosed.** It contains no domain code; scaffold and agent lines are
   reported separately.
9. **The baselines use Marshal's frozen contract, and the reported comparison is graph vs one-shot agent.**
   The single-agent baseline shares Marshal's scaffold, tools, sandbox, holdout and gates, but gets one
   attempt and no feedback, so it is set up to lose on rework. A fairer arm (the same reviewer, join and rework
   budget as Marshal; graph `baseline-reviewed.v1`) is built and passed one smoke run, but has no recorded
   comparison yet. The rule for that comparison, written and RFC 3161-timestamped before any such run, is
   [docs/COMPARISON-RULE.md](docs/COMPARISON-RULE.md). The brownfield tickets have no hidden tests of their
   own: their holdout column is Scenario A's holdout, run as a regression check.
10. **Not a records system and not a supervision system.** Regulatory frameworks are cited only as
    "maps to".
11. **Model vendors receive workspace contents.** Use only with code that may leave the firm.
12. **Claude Code's own behaviour is a dependency.** We set the system prompt and the tool set, and record
    the version and flags of every session; sampling temperature cannot be set through it.
13. **Early cutoff is not implemented.** A re-plan re-runs every node that declares a changed requirement,
    even if its frozen tests would still pass.
14. **Approval packets are reviewed as files.** A person reviews the exported packet directory and signs on
    the command line; there is no review UI.
15. **The security gate is change control, not a scanner.** T2 checks the diff for hidden characters and
    secret-shaped strings, changes to build or test configuration (which need an approval), outbound network
    calls and sensitive-data logging in production code, ticket constraints, reverted external changes,
    zero-downtime migration rules and API policy. It runs no static-analysis security scanner and no
    dependency-vulnerability scan (the sandbox has no network). Static analysis in the build is Error Prone
    and ArchUnit, in T4; the scaffold produces a CycloneDX bill of materials. → The firm's scanners as an
    additional gate, fed from the bill of materials.
16. **Lineage matches tests by name.** `marshal lineage` links a requirement to the frozen contract tests
    whose names carry its number (`req003_...`), among the tests the current ticket added. A test named
    without the number is not linked.
17. **Review is budgeted, so a late finding can ship as an open item.** A fresh reviewer finds new edge cases
    every round, so a proven high-impact finding blocks only in the first two review rounds. One proven later
    becomes a follow-up ticket and is listed under `open_review_findings` in the change record, which the
    release approver signs. Medium and low findings never block. → A firm would tune the budget and the
    impact rubric per risk tier. Revisit: if released changes carry open findings that matter.
18. **Re-planning on a requirement change is tested, not shown live.** The recorded runs show a re-plan
    caused by another team's change and a person's design rejection; a mid-run change to a requirement is
    covered by `ReplannerTest` only. There is no command for a requester to amend a ticket mid-run.
19. **Rollback means discarding unapplied work.** A failed or cancelled attempt never reached the main
    workspace, so rolling it back is exact. Reverting a change after it was applied is a new change through
    the same graph; there is no deployment to roll back.
20. **Crash recovery is at-least-once, not exactly-once.** Replay is exact, but the live executor keeps no
    ledger of effects it has applied. A crash after an agent attempt or a commit and before its result is
    logged repeats it on restart (and the budget counts it once). A crash between the planner's success and
    the task splice loses the splice, so the implementation stage never expands and the run escalates. A
    crash inside applying another team's change or a contract amendment can leave the change merged without
    its re-plan, or make the restart fail. A late result from a cancelled planner attempt could write a splice
    that no later replay accepts (narrow; not seen in a run). After a compensation fails (`NEEDS_HUMAN`), the
    only way out is a stop, and the run then ends FAILED. → Log intent before each effect and look it up on
    restart; write the splice with the planner's success in one append; a recovery command for `NEEDS_HUMAN`.
21. **Two checks have no unit test.** The agent session must report its tool list and its model (a session
    that reports neither fails closed); the parsing that feeds these checks is exercised only by live runs.
22. **The recorded runs predate the last hardening pass.** Scenarios A and B were recorded with an earlier
    build of the orchestrator. The fixes from a later adversarial review (approvals re-verified against the
    run's own trust set, superseded requests voided, a per-run lease, tighter path and content rules, fail-closed
    session checks) are covered by unit tests and the replay demo; only Scenario C's answered run (`c-1`,
    jar `c75670f4`) used them. The shipped jar (`82462094`) adds fixes made after `c-1`: the patch-filter bypass and the
    other items closed by the second review (item 6), the demo's gate prompt now fails closed, and the
    sandbox keeps the end of long output (item 25). Each run's jar is recorded in its
    `run.config`.
23. **A rejection at H2 goes back to the architect, even when it asks for a new requirement.** The graph sends
    an H2 rejection to the design step (D1), and only the analyst may write `spec/spec.yaml`. In the recorded
    Scenario C run the owner rejected H2 to add a requirement (stats dates are UTC). The architect could not add
    it to the spec, said so in writing, and recorded it as REQ-007 in the design, a new ADR, the OpenAPI document
    and the task plan's tests; the owner then approved. The behaviour was built and tested, but the spec and the
    frozen contract do not carry the requirement. → Route a rejection to the analyst when it changes what is
    asked for, and to the architect when it changes how. Found by a person at a gate in a live run.
24. **The demo launcher is tested on Linux only.** `./demo` was run in clean containers covering a bare
    machine, no Java, Java 17 only, no ssh-keygen, the Codespaces image and a failure mid-run. The macOS
    branch of `./demo` and the Windows launcher (`demo.cmd`, `demo.ps1`) are written for those systems but have
    not run on them. Codespaces is the path that needs nothing from the reader's machine.
25. **A long build log loses its own errors.** The sandbox keeps the first 256 KB of a command's output, and
    the gates build their feedback from the `[ERROR]` lines in it. A full `mvn verify` on the product writes
    about 950 KB, with the error summary at the end, so a build that fails late reaches the agent as a failure
    with no reason. In `c-1` a contract amendment broke the formatter in a frozen test; the implementer, who may
    not edit that test, re-ran six times blind and said in writing that it could not see what failed. The
    operating agent found the cause by re-running the build in a copy of the sandbox; a second signed
    amendment fixed it.
    This is finding 4 in BUILD-LOG again, from a different cause. → Keep the end of the output, not the start,
    and fail the gate as "no reason captured" instead of sending empty feedback to rework. Also: run the
    formatter on a contract amendment before it is signed. *Fixed after `c-1`:* the sandbox now keeps the
    start and the end of text output (`CaptureTest`); the recorded runs used the earlier behaviour.
26. **An escalation can be overtaken by a sibling's rework.** In `c-1`, T4 escalated on its rework limit
    while T1's failure of the same build sent the implementer back; the new implementation re-ran T4, so three
    of T4's four escalations ended without a person's decision. Each re-run was legitimate (new code), but an
    escalation should hold its node until a person decides. Because escalation wait and machine work
    overlapped, the run's machine time is understated by roughly a quarter of an hour. → Keep an escalated
    node escalated until it is resolved, whatever happens upstream.
27. **Smaller gaps from the second adversarial review (2026-12-08), open.** An approval is bound to its
    packet until it is signed; after that, a later change is caught only if the graph re-plans that gate
    (`Approvals.voidIfStale` exists but is not wired in). The architect can create a file where the design
    archive's folder should be, which makes archiving fail; a nested `.git` directory below the root is not
    denied. CODEOWNERS is matched on paths, not Java packages. The contract lock finds tests by a pattern
    (`@Test void`), so a parameterized test could be listed without running. The check that a reviewer's test
    reproduces its finding trusts the test reports the build wrote. → Wire the stale check to every change
    that lands after a grant; deny those paths; match owners by package; read the executed-test list from the
    compiled classes; take the reproduction result from the orchestrator's own run of that one test.

## C. Addressed by design

- **Authorship.** `BUILD-LOG.md` records, by date, what the agent built, what was found wrong and how it
  was fixed, and which entries the agent wrote under the owner's direction.
- **App-quality variance.** Seeded scaffold, a black-box contract, hidden holdout tests and gates in a
  clean sandbox bound how bad a generated change can be; variance across runs is reported.
- **Design history.** Each ticket's architect rewrites `docs/design/DESIGN.md`, so at release readiness the
  orchestrator archives the released design as `docs/design/history/<ticket>.md`, which agents cannot write.
  READMEs cite the archived copy or an ADR, never the working file.
- **"Does it fit our toolchain?"** Jira-shaped tickets with Definition of Ready/Done, a change record in the
  shape a change advisory board expects, and ticket constraints for brownfield changes.
