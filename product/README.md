# The generated service

`url-shortener/` is the URL shortener as the agents left it at the end of the Scenario B chain:
Scenario A built it from the seeded scaffold, the disclosed legacy patch was applied, and then the four
brownfield tickets (URL-301 to URL-304) changed it in turn. It is here so the output can be read without
tooling. Nothing in it was edited by hand after the runs. The orchestrator removes each ticket's working
files (`spec/`, `plan/`, `review/`) when it freezes a base for the next ticket, so they are not here; they
are in the bundle's history and in each run's report.

- **Source of truth:** `goldens/chain-c1-final.bundle`, commit `ae83e3e37b38`. This folder is
  `git archive` of that commit. `tools/check-product-export.sh` re-derives it and fails on any difference.
- **History:** the bundle holds all 73 commits. Most are one accepted agent attempt each, with the agent's
  own summary as the message; the rest are the seeded scaffold, the legacy patch, a colleague's migration
  (a fixture) and the orchestrator's own housekeeping commits. `git clone -b main goldens/chain-c1-final.bundle shortlink && git -C shortlink log` shows them.
- **Where to start:** [README](url-shortener/README.md) (written by the writer agent, including the known
  issues it chose to disclose), [OpenAPI](url-shortener/api/openapi.yaml), the
  [16 ADRs](url-shortener/docs/adr/) the architect agent wrote, and the
  [frozen contract tests](url-shortener/src/test/java/app/shortlink/contract/).
- **Who wrote what:** the scaffold (build file, base configuration, architecture rules) is seeded and holds
  no domain code. `CODEOWNERS`, `HOUSE-RULES.md`, `CONVENTIONS.md`, `release-calendar.yaml` and the tests
  under `src/test/java/app/shortlink/consumer/` are brownfield fixtures that stand in for other teams.
  Everything else was written by agents under the gates.
