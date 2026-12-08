# Reliability metrics across every recorded run

The brief asks for success rate, retry and rollback frequency, MTTR and end-to-end latency. Each run's
`evidence.html` reports them for that run. This page puts **every run in the event-log database** side by
side, including the ones that failed, were stopped, or were abandoned while the orchestrator itself was being
fixed. Nothing is left out to make a rate look better.

- Every number is computed by `marshal metrics` from the event logs. The raw output, with the definition and
  population of each metric, is in [`evidence/metrics-all-runs.json`](../evidence/metrics-all-runs.json);
  `tools/metrics-table.py` formats it and counts the runs by outcome.
- Run names: `a-` is Scenario A (greenfield), `b1-` to `b4-` the four brownfield tickets, `c-` Scenario C
  (ambiguous), `baseline-` a single agent with no graph. The runs whose results are in the README are `a-trial-4`, the clean brownfield chain (`b1-c1`,
  `b2-c1`, `b3-c1`, `b4-c1-r2`), `c-1` (Scenario C, answered and signed by a person) and `baseline-4`,
  `baseline-b3-1`, `baseline-b4-1`. The others are the
  earlier attempts that found the defects listed in [BUILD-LOG.md](../BUILD-LOG.md).
- The tables are computed by one orchestrator build (jar `60c9232e`, the one that produced this table before
  `c-1` was added), so the earlier rows are unchanged; it replays `c-1` without error. The runs themselves
  were recorded with several builds; each run's `run.config` names its own. The current build classifies two old runs
  differently (`a-trial-3` as abandoned, and `b3-c1` as unassisted because its rejection was scripted).
- One run, `a-trial-1`, predates the event store's separate test database and is not in the log (BUILD-LOG,
  "Trial a-trial-1").

## How to read these numbers

1. **This is a development history, not a benchmark.** Most stopped runs were stopped because they exposed a
   defect in the orchestrator, a gate or a ticket fixture. The orchestrator was then fixed and the ticket run
   again. A failure rate here measures how often the first version of something was wrong, which is what a
   build log should show.
2. **n is small.** There is one clean run per scenario arm. The same agent configuration can end
   differently from one run to the next, so ranking two setups needs many runs, not one.
   The comparisons with the single-agent baseline are therefore paired case studies. No confidence intervals
   are printed, because none would be honest at this n.
3. **"Completed" is not "released", and not always "unassisted".** A completed run passed every stage and gate in its graph. For the graph runs that includes a signed
   release gate, but the signer was the scripted approver, whose signature is marked non-releasable (the
   single-agent baseline graph has no approval gates at all). A run counts as completed with a decision from outside the graph when an escalation was resolved or an approval was rejected along the way. That includes the scripted
   design rejection in `b3-c1`, which was planned and is labelled NOT HUMAN in the log.

## Per run

| Run | Outcome | First-pass nodes | Attempts that were retries | Rollbacks | Recovery time p50 / p95 (n) | Escalations | Wall clock | Policy denials / tool calls | List-price cost |
|---|---|---|---|---|---|---|---|---|---|
| `a-trial-2` | abandoned (log does not replay) | 100% of 6 | 0% of 7 | 0 | – | 0 | 14m 52s | 0 / 92 | $3.90 |
| `a-trial-3` | completed, with a decision from outside the graph | 68% of 19 | 76% of 79 | 4 | 9m 37s / 46m 27s (14) | 3 | 2h 06m | 21 / 1479 | $26.45 |
| `a-trial-4` | completed, with a decision from outside the graph | 95% of 19 | 57% of 44 | 0 | 28m 45s / 55m 47s (5) | 1 | 1h 57m | 15 / 1105 | $23.73 |
| `b1-c1` | completed, unassisted | 93% of 15 | 6% of 16 | 1 | 1m 55s / 1m 55s (1) | 0 | 23m 43s | 0 / 201 | $3.61 |
| `b1-trial-1` | stopped safely | 75% of 8 | 27% of 11 | 4 | 2m 18s / 2m 18s (1) | 1 | 19m 45s | 0 / 176 | $4.87 |
| `b1-trial-2` | stopped safely | 83% of 12 | 57% of 28 | 1 | 2m 14s / 2m 14s (1) | 1 | 1h 36m | 0 / 259 | $4.79 |
| `b1-trial-3` | completed, unassisted | 93% of 15 | 6% of 16 | 1 | 2m 48s / 2m 48s (1) | 0 | 35m 01s | 0 / 236 | $4.08 |
| `b2-c1` | completed, unassisted | 100% of 15 | 0% of 15 | 0 | – | 0 | 45m 14s | 1 / 205 | $4.92 |
| `b2-trial-1` | stopped safely | 86% of 7 | 22% of 9 | 3 | – | 1 | 12m 29s | 0 / 131 | $4.26 |
| `b2-trial-2` | stopped safely | 88% of 8 | 20% of 10 | 3 | – | 1 | 29m 24s | 0 / 255 | $8.03 |
| `b2-trial-3` | completed, unassisted | 100% of 15 | 0% of 15 | 0 | – | 0 | 1h 05m | 1 / 293 | $6.43 |
| `b3-c1` | completed, with a decision from outside the graph | 94% of 17 | 37% of 27 | 1 | 1m 04s / 24m 54s (2) | 0 | 1h 23m | 2 / 627 | $14.11 |
| `b3-trial-1` | stopped safely | 100% of 2 | 0% of 2 | 0 | – | 0 | 1m 38s | 0 / 12 | $0.29 |
| `b3-trial-2` | stopped safely | 69% of 13 | 59% of 32 | 1 | 1m 59s / 1m 59s (1) | 1 | 1h 13m | 1 / 601 | $16.83 |
| `b3-trial-3` | escalated, left waiting | 86% of 14 | 30% of 20 | 3 | 1m 44s / 1m 44s (1) | 1 | 1h 16m | 6 / 538 | $14.07 |
| `b3-trial-4` | completed, with a decision from outside the graph | 88% of 16 | 50% of 32 | 0 | 39m 25s / 1h 19m (3) | 1 | 2h 34m | 6 / 668 | $15.52 |
| `b4-c1` | escalated, left waiting | 88% of 8 | 11% of 9 | 2 | – | 1 | 9m 47s | 3 / 147 | $3.91 |
| `b4-c1-r2` | completed, unassisted | 100% of 16 | 0% of 16 | 0 | – | 0 | 1h 01m | 1 / 322 | $7.73 |
| `b4-trial-1` | completed, with a decision from outside the graph | 75% of 16 | 54% of 35 | 3 | 16m 32s / 45m 57s (7) | 1 | 1h 55m | 1 / 628 | $19.79 |
| `baseline-1` | abandoned | – of 0 | 0% of 1 | 0 | – | 0 | 0s | 0 / 0 | $0.00 |
| `baseline-2` | escalated, left waiting | 0% of 1 | 0% of 1 | 1 | – | 1 | 18m 08s | 4 / 125 | $4.81 |
| `baseline-3` | completed, with a decision from outside the graph | 50% of 4 | 33% of 6 | 0 | 5s / 36s (2) | 2 | 25m 17s | 7 / 138 | $5.20 |
| `baseline-4` | completed, unassisted | 100% of 4 | 0% of 4 | 0 | – | 0 | 19m 54s | 5 / 128 | $4.43 |
| `baseline-b3-1` | completed, unassisted | 25% of 4 | 43% of 7 | 0 | – | 0 | 28m 57s | 1 / 116 | $2.42 |
| `baseline-b4-1` | escalated, left waiting | 75% of 4 | 0% of 4 | 0 | – | 1 | 46m 05s | 1 / 92 | $2.53 |
| `c-noanswers-1` | stopped safely | 0% of 1 | 50% of 2 | 2 | – | 1 | 2m 59s | 0 / 16 | $0.38 |
| `c-noanswers-2` | stopped safely | 100% of 2 | 0% of 2 | 0 | – | 0 | 11m 18s | 0 / 5 | $0.12 |
| `c-1` | completed, with a decision from outside the graph | 67% of 15 | 71% of 52 | 2 | 29m 17s / 1h 07m (13) | 6 | 5h 00m | 1 / 572 | $10.59 |

| Across all runs | Value | n |
|---|---|---|
| Runs started | 28 | |
| Completed (every stage and gate in the run's graph passed) | 14 (50% of started) | 28 |
| Completed with no decision from outside the graph | 7 (25% of started) | 28 |
| Nodes that passed on their first attempt | 85% | 276 |
| Attempts that were retries or rework | 45% | 502 |
| Rollbacks (a failed attempt's sandbox discarded) | 32 | |
| Node failures recovered inside the run | 52 of 78 | 78 |
| Recovery time, p50 / p95 | 12m 12s / 1h 00m | 52 |
| Escalations to a person | 24 | |
| Policy denials | 77 | 9167 tool calls |
| List-price cost | $217.82 | 278 agent sessions |

## What each column means

| Column | Definition (as computed) |
|---|---|
| Outcome | The run's status when its log is replayed. "Stopped safely" means running work was cancelled and rolled back and the run can be resumed. "Escalated, left waiting" runs are kept in that state on purpose, as evidence. |
| First-pass nodes | Nodes whose first execution attempt succeeded, over nodes with a decided first attempt. Human approvals are excluded. |
| Attempts that were retries | Execution attempts beyond each node's first (retries and rework re-runs), over all execution attempts. This is the brief's retry frequency. |
| Rollbacks | Node attempts rolled back by compensation (undoing a failed step, as in the saga pattern): the attempt's disposable sandbox was discarded and nothing reached the main workspace. A safe stop also rolls back whatever was running. This is the brief's rollback frequency, as a count. |
| Recovery time | The brief's MTTR. Time from a node failure the scheduler accepted to that node's next success, excluding time spent waiting on a person. Reported as median and 95th percentile with the number of recovered failures, never as a mean: with a handful of episodes a mean hides the spread. |
| Escalations | Times the run stopped and asked a person, after the automatic steps (retry with feedback, fresh context at higher effort) were used up or could not help. |
| Wall clock | End-to-end latency from run start to its last event, including waits. Each run's `evidence.html` splits this into machine time, time waiting on approvals and time waiting on escalations. |
| Policy denials | Tool calls the gateway refused, over all tool calls. |
| List-price cost | Tokens at the provider's public list price, as reported by each agent session. |

**A note on "MTTR".** The brief's term is kept as the column's meaning. The DORA programme retired the name in
2023 in favour of "failed deployment recovery time", because the old term did not separate failures caused by
a change from other failures. Nothing here deploys, so the measured thing is recovery of a failed node inside a
run, and it is labelled that way.

## Approval load

Human gates are only useful if a person can actually review what is put in front of them. Each run has
three human gates (answers to clarifying questions, the spec with its contract and plan, and the release),
so three signatures when nothing is rejected, one more for each rejection that is then re-reviewed, and one
decision per escalation. Before Scenario C the most any recorded run requested was four; `c-1`, where a person answered, rejected
a design, amended the contract twice and resolved three escalations, needed nine signed decisions (six
approval requests, one of them rejected, and three escalation decisions). Each request is a packet of files whose digests are bound into
the signature, so what was signed is what was reviewed. In `c-1` every one of them was signed by a person; in the other recorded runs they came from the
scripted CI approver, which is labelled NOT HUMAN and whose approvals are recorded as not releasable; see "Who approved what" in the
[README](../README.md).
