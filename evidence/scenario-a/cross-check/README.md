# Cross-check: reviewer-proven defects against the single-agent baseline

Marshal's reviewer confirmed defects in trial 4, each with a reproduction that failed at the time. Those
reproductions were written against trial 4's internals, so the agent operator ported them to black-box
HTTP using only the frozen contract's helpers (`CrossCheckHttpTest.java`). The same file then runs unchanged
against both final workspaces, offline, in the hardened sandbox image (`run.sh`).

Where the reviewer accepted either a refusal or a correct result, the port accepts both. Finding F9 (a cache
load that can pin virtual-thread carriers during a database outage) needs internal access and is not ported.

| Workspace | Checks | Failing |
|---|---|---|
| Marshal, trial 4 (final) | 15 | 0 |
| Single-agent baseline 4 (final) | 15 | 3 |

Defects present in the baseline:

| Finding | Check | What happens in the baseline |
|---|---|---|
| F4 | `f04_acceptedAliasErrorRedirects` | `error` is accepted as an alias (201), but `GET /error` answers 500: the link never redirects |
| F6 | `f06_replayAfterExpiryStillReturnsTheLink` | An identical idempotent retry after the link's expiry answers 400 instead of the original link |
| F15 | `f15_sharpSHostIsNotRetargeted` | `https://faß.de/x` is stored as `https://fass.de/x`, a different registrable domain from the one browsers resolve (`xn--fa-hia.de`) |

The baseline handles the other ported cases correctly (for example it refuses the compatibility-character
and percent-encoded host bypasses that Marshal's first implementation accepted). Both runs passed the same
frozen contract and the same 12 hidden holdout tests, so none of the three defects is visible to the
acceptance gates; they were found only because the reviewer had to prove each finding with a failing test.

n=1 per arm; this shows that the review stage finds defects the contract misses, not a defect rate.

Reproduce (needs Docker and the sandbox image from `make sandbox`; both final workspaces ship in
`evidence/workspaces/`):

    ./run.sh ../../workspaces/a-trial-4.bundle marshal-a-trial-4
    ./run.sh ../../workspaces/baseline-4.bundle baseline-4

Surefire reports for both runs are under `results/`.
