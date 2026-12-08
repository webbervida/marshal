# Comparison rule for the recorded runs

Written 2026-12-07, before the first recorded run, and timestamped with RFC 3161 (`COMPARISON-RULE.md.tsr`
beside this file; verify with the command at the end). It replaces the rule in BUILD-LOG ("Brownfield
baseline: comparison rule"), adding a third arm after an adversarial review pointed out that a one-shot baseline
with no feedback is set up to lose.

## The question

Does Marshal's graph (requirements, clarifying questions, design, a frozen contract, a task plan, parallel
verifiers, review, human gates) produce a better result than a single agent, once that single agent gets the
same review and the same chances to fix its work?

## The arms

All three arms get the same ticket, scaffold or base, frozen contract (copied from the graph run), hidden
holdout, tools, sandbox, gateway rules, model (claude-opus-5-5 for implementation; the reviewer's model is the
same in both arms that have one), gates and budget cap.

| Arm | Graph | What it gets | What it does not get |
|---|---|---|---|
| Marshal | `sdlc.v3` | everything in the graph, including three signed human gates | |
| Single agent, reviewed | `baseline-reviewed.v1` | one implementer session with the raw ticket; the same gates, reviewer and join; the same rework budget (3 rounds at each gate, 2 blocking review rounds); the same per-attempt test check as Marshal's implementers | requirements, questions, design, contract authoring, task plan, parallel regions, documentation stages, release readiness, human gates |
| Single agent, one shot | `baseline.v1` (A), `baseline.v2` (B3, B4) | one implementer session with the raw ticket | everything else: the gates only measure and never send work back |

Runs: Scenario A gets all three arms (`a-1`, `reviewed-a-1`, `baseline-a-1`). B3 and B4 get Marshal and the
one-shot arm (`b3-r1`, `baseline-b3-1`, `b4-r1`, `baseline-b4-1`), as before.

## What is measured, for every arm

- Frozen contract and hidden holdout (T1). For B3 and B4 the hidden holdout is Scenario A's, run as a
  regression check; the brownfield tickets have no hidden tests of their own.
- Security and change control on the diff (T2), and the ticket's constraints.
- Mutation score against the ticket's rule (T4).
- Defects: every defect the Marshal run's reviewer proved is ported to a black-box HTTP test and run against
  every arm's final code. Every arm that has a reviewer has its proven defects ported the same way and run
  against the other arms, so defects are looked for in both directions.
- Cost (USD as reported by the agent runtime), agent time and wall-clock time.
- Open findings at the end (advisory findings and those deferred to follow-up tickets).

## The rule

- Each comparison is reported as it comes out, in a table with every arm, including results that favour a
  single agent.
- If the reviewed single agent matches Marshal on contract, holdout, constraints and ported defects at lower
  cost, that is the headline: the graph's value is then stated as governance, traceability and
  recoverability, not output quality.
- If the one-shot arm fails where the reviewed arm passes, the difference is attributed to review and rework,
  not to the graph.
- One run per arm: the results are illustrative, not statistically significant, and are labelled that way.
- No run is repeated to get a better result. A run is redone only if the record itself is corrupted (an
  orchestrator defect that writes a wrong event or breaks the chain), and any redo is reported.

## Verifying the timestamp

    openssl ts -verify -in docs/COMPARISON-RULE.md.tsr -data docs/COMPARISON-RULE.md -CAfile <TSA root bundle>

The timestamp's time must be earlier than the first event of every recorded run.
