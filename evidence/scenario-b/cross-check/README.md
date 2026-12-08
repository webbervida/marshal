# Cross-check: B3's reviewer-proven defect against the single-agent baseline

In chain c1's B3 run, the reviewer proved finding F1 with a failing test. The key lookup succeeds, but no
database connection can be opened for the campaign statistics query. The route must then answer
`503 unavailable`, as `api/openapi.yaml` states. c1's implementer fixed it in one round.

The baseline built the same route with its own class names. `CampaignStatsDbOutageCrossCheckTest.java` is the
reviewer's test with only those names changed (`CampaignStatsService` becomes `CampaignAnalyticsService`).
Each file runs against its run's final workspace, offline, in the hardened sandbox image (`run.sh`).

| Workspace | Test | Result |
|---|---|---|
| Chain c1, B3 final (`b3-c1`) | `CampaignStatsDbOutageReviewTest` (original) | passes |
| Single agent, B3 final (`baseline-b3-1`) | `CampaignStatsDbOutageCrossCheckTest` (ported) | fails: `Status expected:<503> but was:<500>` |

Both runs passed the same frozen contract, the same N-1 check and the same 12 hidden holdout tests, so the
acceptance gates cannot see this defect. It was found only because the reviewer had to prove each finding with a
failing test. n=1 per arm.

Reproduce (needs Docker and the sandbox image from `make sandbox`; both workspaces ship in
`evidence/workspaces/`):

    ./run.sh ../../workspaces/b3-c1.bundle CampaignStatsDbOutageReviewTest.java b3-c1
    ./run.sh ../../workspaces/baseline-b3-1.bundle CampaignStatsDbOutageCrossCheckTest.java baseline-b3-1

Surefire reports are under `results/`.
