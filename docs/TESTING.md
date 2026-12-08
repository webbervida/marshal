# Testing

## What is tested, and how

| Layer | What | Where |
|---|---|---|
| Scheduler | Scenario tests (parallel regions, rework, rejection, fallback chain, breaker, budget, stop/resume, crash at every point, exact replay) | `engine/SchedulerTest` |
| Scheduler | Seeded property test: 500 random DAGs with random faults, stops and approvals; invariants: dependencies respected, no effect issued twice, every failed agent attempt compensated once, safe stop leaves nothing running, no success without a signature on every human node, live state equals a replay. A failing seed is printed | `engine/SchedulerPropertyTest` |
| Re-planning | REQ-level invalidation and reuse; org-context changes; a finished run is never reopened | `engine/ReplannerTest` |
| Event loop | Durable human wait across processes; crash mid-node then resume re-issues only in-flight work | `run/OrchestratorTest` |
| Event store | Hash chain, every tamper type, concurrent appends, database-enforced append-only, blobs | `store/*Test` |
| Anchors | Git and RFC 3161 anchors (against a local test timestamp authority); a full rewrite passes local verify and is caught by the anchor | `anchor/*Test` |
| Approvals | Signatures, nonce replay, expiry, digest change voids, roles per profile; operator commands attributed by the signing key's role, an approval signature never accepted as an operator signature | `approvals/*Test` |
| Trust boundary | Every escape path an agent could try (build config, hooks, JUnit/ArchUnit config, `.gitignore`, traversal, symlinks inside and outside the workspace, bidi characters, secrets) | `gateway/PathPolicyTest`, `SymlinkEscapeTest`, `ContentPolicyTest` |
| Record/replay | A recorded run replays with live signatures; a rejection takes no invented path | `demo/RecordReplayTest` |
| Determinism | The graph hash is identical in a fresh JVM | `graph/GraphHashStabilityTest` |
| Boundaries | ArchUnit: the engine is pure; agents cannot reach approvals | `arch/ArchitectureTest` |
| Documents | No compliance claims, placeholders or personal references; every relative link resolves | `arch/DocLintTest` |
| SLOs | Alert rules well formed and tied to objectives | `run/SloRulesTest` |
| Metrics / evidence | Metric definitions on hand-built logs (duplicates, stale results, rescues); HTML escaping and self-containment | `metrics/*`, `evidence/*` |

## Chaos matrix (`make chaos`)

Each case drives the real orchestrator with one injected fault: crash before a side effect, crash after a
side effect (applied once by the chaos executor, which keeps a ledger of applied effects; the live executor
does not, see LIMITATIONS), a parallel branch failing (siblings cancelled, rework), a compensation
failing (`NEEDS_HUMAN`), an approval timing out (safe stop), a stop during the fan-out (then resume), a
provider outage (backoff, breaker, safe stop, resume), and main moving under the run during the fan-out (applied
at a safe point; the verifiers re-run on the new code, earlier work is reused). The same eight cases run in the
JUnit suite (`chaos/ChaosMatrixTest`).

## Live runs

Agents and gates are real: headless Claude Code through the gateway; gates in fresh hardened sandboxes;
the hidden holdout; the executed-test manifest. The single-agent baseline gets the same scaffold, frozen
contract, tools, sandbox, holdout and gates. Results, with their n, are in the reports under `evidence/` and, for every run, in [METRICS.md](METRICS.md).

## What the tests do not prove

- That agents will succeed on a different ticket: live runs are few, and rates are shown with their n.
- That the sandbox stops a determined attacker: a container is not a VM boundary.
- That prompt injection cannot steer an agent: the design bounds what a steered agent can do.
- That replay says anything about model capability: it proves orchestration only.
