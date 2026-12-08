# ADR-001: A small hand-rolled engine, not Temporal, LangGraph or the agent runtime's own workflows

**Status:** accepted

**Context.** The orchestration has to be explainable transition by transition in a review, replayable
exactly, and testable under injected faults. Workflow frameworks bring behaviour that is hard to see in
a short review: unbounded default retries, re-running an interrupted node from the top, serialization
formats we do not control.

**Alternatives considered.**

- *Temporal.* The right production home (mapping below). Its AI integrations now reuse recorded activity
  results on replay and put retries in one layer, which is the same model as this engine. Not used here
  because a reviewer would need a Temporal cluster to run anything, and the transitions would be in a
  library, not on the page.
- *LangGraph.* Checkpointed graphs with interrupts for human input. An interrupted node re-runs from its
  top on resume, so side effects before the interrupt must be made idempotent by hand; and its state is
  tied to its own serialization.
- *Claude Code dynamic workflows.* The agent runtime can itself run a deterministic script over
  sub-agents. Its documentation is explicit about the limits that matter here: a workflow cannot take user
  input mid-run (sign-off between stages means splitting into separate workflows); a resume re-runs every
  agent call after the first one that changed or failed, where this engine invalidates only the nodes that
  declare the changed input; and a run cannot be resumed from a fresh session. It also has no notion of a
  signed approval or an external record. It is a good way to fan out work inside one stage, not a
  governance layer.

**Decision.** A pure scheduler (`Scheduler.step(state, event) -> (state, commands)`) over an
append-only event log, with a thin event loop that executes commands on virtual threads. The scheduler is about 550 lines
(the whole engine package about 1,100); node transitions are one table.

**Consequences.** We own correctness, so it is covered by scenario tests, a 500-seed property test,
a crash-at-every-point resume test and the chaos matrix. In production this would run on Temporal or
the firm's standard engine. The concepts map directly:

| Marshal | Temporal |
|---|---|
| Run (event log) | Workflow execution (history) |
| `Scheduler.step` | Workflow code (deterministic) |
| `StartNode` executed by the executor | Activity |
| Idempotency key `run:node:attempt:step` | Activity ID + idempotent activity |
| `ScheduleRetry` with jittered backoff | Activity retry policy |
| Approval / stop / resume events | Signals |
| Compensation (discard attempt sandbox) | Saga compensation |
| Rebuild state from the log | Replay |
