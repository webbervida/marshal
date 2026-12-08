# ADR-003: Single writer, disposable attempt sandboxes, parallel verifiers

**Status:** accepted (revised during the build)

**Context.** The first design let parallel agent nodes (docs draft, design, contract) share one
workspace. A compensation (git reset) of one node could erase another node's in-progress work, and a
crashed attempt could leave partial edits behind.

**Decision.** Every agent attempt and every verifier runs in its own sandbox cloned from the main
workspace. Only the orchestrator writes the main workspace: it applies the attempt's patch, filtered
to the paths the role may write, after the attempt passed its checks, and commits. The main workspace's
history is exported as a git bundle after each commit, so a lost container is rebuilt from it.

**Consequences.** Compensation is exact and cheap (discard the sandbox). Parallel nodes cannot see or
damage each other's partial work. Implementation tasks still run one at a time (they edit the same
code; a task plan must be a chain, which the splice enforces); readers and verifiers run in parallel. One
orchestrator process drives a run at a time (a database lease on the run id). Cost: a container start (~4 s) per attempt.
