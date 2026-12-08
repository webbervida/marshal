# Scenarios

Each scenario is a ticket run through the same graph: `graph/sdlc.v2.yaml` for A and B, `sdlc.v3` for `c-1`
(v3 changes only the node descriptions; nodes, edges and limits are the same). Results for each shipped run,
with timelines, attempts, approvals, gate outcomes and metrics, are in its report under `evidence/`; every
run, including the ones that failed, is in [METRICS.md](METRICS.md).

## A. Greenfield, well-defined: URL-101

**Decomposition.** The analyst turns ten acceptance criteria into testable REQs (each with observable
checks) and asks only questions whose answers would change a check. The architect writes the OpenAPI
document, a design and ADRs. The planner proposes three to five vertical-slice tasks; the orchestrator
validates the plan (a DAG with one sink, every REQ owned by exactly one task) and splices it into the
implementation stage.

**Orchestration.** All three parallel regions run: docs drafting beside design; contract authoring beside
planning, synchronized at the spec/contract/plan approval; four verifiers after implementation, joined
with all-must-pass. Failing gates send the last task back with structured feedback (bounded rework).

**Validation.** A black-box contract that must fail on the bare scaffold before it is frozen; hidden
holdout tests written against the ticket; executed-test manifest; security and ticket-constraint checks;
review findings that block only with a failing reproduction; mutation score; a signed release.

**Baseline.** The same ticket, frozen contract, scaffold, tools, sandbox, holdout and gates, given to one
agent with no graph. The comparison rule was fixed before the runs: if the baseline matches Marshal's
outcome at lower cost, that is reported plainly, and Marshal's value is stated as governance,
traceability and recoverability rather than capability.

## B. Brownfield: four changes on a golden base

The golden base is a finished Scenario A codebase frozen as a git bundle, plus a disclosed
"legacy patch" (a god-service, a missing index, a stale README section, an expired-link bug) and the org
fixtures: CODEOWNERS, house rules (which the README contradicts), a release calendar, and tests owned by
other teams (a consumer contract and a metric-name snapshot).

| Phase | Ticket | Constraint enforced | What it shows |
|---|---|---|---|
| B1 bug | URL-301 | reproduce first: new contract tests must fail on the base | the failing test is frozen before the fix |
| B2 refactor | URL-302 | existing tests frozen; API unchanged; characterization contract: must pass on the base | behaviour preserved, structure improved |
| B3 enhancement | URL-303 | additive API only; feature flag off by default | impact analysis, a rejected design, an external change mid-run |
| B4 tests and docs | URL-304 | `src/main/**` frozen; characterization contract | stronger tests and correct docs with zero production change |

**Which way the contract points.** The ticket sets it (`constraints.contract`). For new behaviour or a bug
(A, B1, B3) the contract must fail on the base before it is frozen. A behaviour-preserving change (B2, B4)
cannot be reproduced first: there is nothing to fail. Its contract pins today's HTTP behaviour instead, must
pass completely on the base, and the change is held to keeping it green. Structural goals (file sizes,
class layout, unchanged tests, mutation score) are checked by the frozen-test rule, the review and T4, not
by the contract.

**Codebase reasoning.** Before the architect reads anything, the orchestrator computes an impact
baseline from the code (package imports, routes per controller, tables per migration, files that
mention the ticket's terms). The architect states its own predicted file list; both are scored for
precision and recall against the files that actually changed.

**Other teams.** A colleague's merge or a platform-library release arrives mid-run as an external change;
the orchestrator applies it only when no implementation task is writing, then re-plans on that context key:
verifiers re-run, unaffected work is reused. Changes to paths owned by the platform team need a platform
approver; a release during a freeze needs the break-glass path.

## C. Ambiguous: URL-201

The ticket is one sentence with no acceptance criteria. The Definition of Ready refuses to start work
from a guess: the analyst must ask, and marks each question whose answer is the requester's decision
(scope, purpose, who it serves) as having no safe default. Questions with a safe default may proceed on it,
disclosed as `default_accepted`; the others may not. The scripted CI approver abstains on them, and R3
refuses to apply their defaults. The run then waits durably (the orchestrator can be restarted during
the wait) for a person to answer in `answers.yaml` and sign. With no answers at all the run times out to a safe
stop instead of guessing. A scope answer can defer part of the ticket (custom domains are the obvious
candidate) with a revisit trigger recorded in the spec.

**What is recorded for C.** Both paths. Without answers: the analyst's four questions, each marked as having
no safe default; the scripted approver abstaining; a durable wait across an orchestrator restart; and a safe
stop at the deadline ([report](https://webbervida.github.io/marshal/evidence/scenario-c/c-noanswers-2.html)). Answered, run `c-1`
([report](https://webbervida.github.io/marshal/evidence/scenario-c/c-1.html)): a person scoped the ticket to owner-only click stats
(custom domains and safer links deferred, each with a trigger to revisit), rejected the first design to require
UTC dates, amended a frozen test the new field contradicted, decided three escalations and signed the release.
