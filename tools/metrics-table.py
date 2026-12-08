#!/usr/bin/env python3
"""Turn `marshal metrics --json` output (stdin) into the Markdown tables in docs/METRICS.md.

usage: marshal metrics --json --run A --run B ... | tools/metrics-table.py
Every metric is computed by the orchestrator from the event logs; this script formats them and counts runs
by outcome.
"""
import json
import sys


def dur(s):
    if s is None:
        return "–"
    s = int(round(s))
    h, m, sec = s // 3600, s % 3600 // 60, s % 60
    return f"{h}h {m:02d}m" if h else (f"{m}m {sec:02d}s" if m else f"{sec}s")


def pct(v):
    return "–" if v is None else f"{v * 100:.0f}%"


def num(v):
    return "–" if v is None else f"{int(v)}"


def outcome(r):
    s = r["status"]
    if r.get("replayError"):
        return "abandoned (log does not replay)"
    if s == "SUCCEEDED":
        return "completed, with a decision from outside the graph" if r["humanRescued"] else "completed, unassisted"
    return {"STOPPED_SAFE": "stopped safely", "AWAITING_HUMAN": "escalated, left waiting",
            "RUNNING": "abandoned"}.get(s, s.lower())


d = json.load(sys.stdin)
runs = {r["runId"]: r for r in d["runs"]}
print("| Run | Outcome | First-pass nodes | Attempts that were retries | Rollbacks | Recovery time p50 / p95 (n) "
      "| Escalations | Wall clock | Policy denials / tool calls | List-price cost |")
print("|---|---|---|---|---|---|---|---|---|---|")
total = None
for s in d["scopes"]:
    m = {x["name"]: x for x in s["metrics"]}
    v = lambda k: m[k]["value"] if k in m else None
    n = lambda k: m[k]["n"] if k in m else 0
    if s["name"] not in runs:
        total = (m, v, n)
        continue
    rec = "–" if not n("mttr.p50") else f"{dur(v('mttr.p50'))} / {dur(v('mttr.p95'))} ({n('mttr.p50')})"
    print(f"| `{s['name']}` | {outcome(runs[s['name']])} | {pct(v('node.first_pass_rate'))} of {n('node.first_pass_rate')} "
          f"| {pct(v('node.retry_frequency'))} of {n('node.retry_frequency')} | {num(v('rollback.count'))} | {rec} "
          f"| {num(v('escalation.count'))} | {dur(v('latency.wall'))} | {num(v('policy.denials'))} / {n('policy.denials')} "
          f"| ${v('cost.list_usd') or 0:.2f} |")
if total:
    m, v, n = total
    started = len(runs)
    ok = sum(1 for r in runs.values() if r["status"] == "SUCCEEDED")
    clean = sum(1 for r in runs.values() if r["status"] == "SUCCEEDED" and not r["humanRescued"])
    print()
    print("| Across all runs | Value | n |")
    print("|---|---|---|")
    print(f"| Runs started | {started} | |")
    print(f"| Completed (every stage and gate in the run's graph passed) | {ok} ({round(ok * 100 / started)}% of started) | {started} |")
    print(f"| Completed with no decision from outside the graph | {clean} ({round(clean * 100 / started)}% of started) | {started} |")
    print(f"| Nodes that passed on their first attempt | {pct(v('node.first_pass_rate'))} | {n('node.first_pass_rate')} |")
    print(f"| Attempts that were retries or rework | {pct(v('node.retry_frequency'))} | {n('node.retry_frequency')} |")
    print(f"| Rollbacks (a failed attempt's sandbox discarded) | {num(v('rollback.count'))} | |")
    print(f"| Node failures recovered inside the run | {n('mttr.p50')} of {n('mttr.unrecovered')} | {n('mttr.unrecovered')} |")
    print(f"| Recovery time, p50 / p95 | {dur(v('mttr.p50'))} / {dur(v('mttr.p95'))} | {n('mttr.p50')} |")
    print(f"| Escalations to a person | {num(v('escalation.count'))} | |")
    print(f"| Policy denials | {num(v('policy.denials'))} | {n('policy.denials')} tool calls |")
    print(f"| List-price cost | ${v('cost.list_usd'):.2f} | {n('cost.list_usd')} agent sessions |")
