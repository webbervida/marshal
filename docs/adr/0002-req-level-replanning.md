# ADR-002: Re-plan at the requirement level, not by byte hashes

**Status:** accepted

**Context.** Content-hash invalidation (Bazel/Dagster style) assumes deterministic producers. LLM output
changes on every run, so byte hashes would invalidate everything downstream every time.

**Decision.** The spec is a set of REQ IDs. Each node declares the REQs (and org-context inputs such as
`CTX:platform-catalog`) its output depends on; `*` means the whole spec. A change produces a diff
(added, changed, removed); stale = nodes declaring a changed key plus their downstream closure; everything
else that succeeded is reused. `Replanner` is a pure function; its result is recorded as an event with
what was invalidated, what was reused and why. Agents may propose a re-plan; only the orchestrator applies
one. A finished run is never reopened: a change after sign-off is a new run.

**Consequences.** Invalidation is explainable ("I2 re-ran because CTX:platform-catalog changed").
Approvals bound to old digests are voided by the approval layer. Early cutoff on unchanged frozen tests
is not implemented (stated in LIMITATIONS).
