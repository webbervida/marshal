# 0015: application.yml is the source of truth for the README configuration section

## Context
URL-304 found README "## Configuration" drifting from `src/main/resources/application.yml`: three wrong
defaults (`creations-per-minute` 100 vs 60, `redirect-ttl` 60s vs 30s, `max-size` 10000 vs 100000), one
documented property that does not exist (`shortlink.cache.enabled`: not in the yml, not in
`ShortlinkProperties`, no code reads it) and one undocumented property (`shortlink.clicks.batch-size`).
The ticket forbids production changes (REQ-007), so the drift can be fixed only on the README side. A reviewer
may ask why `cache.enabled` is not implemented, or why the yml is not changed to the README values.

## Decision
- The yml (with the code defaults in `RedirectConfig`/`AnalyticsConfig`, which agree with it) is
  authoritative. The README is corrected to match it; the yml is not touched.
- README rows are exactly the leaf key paths of application.yml, each once, across the two tables under
  "## Configuration" ("Application properties" and "Framework properties set in application.yml").
  The Default/Value cell is the literal yml value; the empty string is written `empty`.
- `shortlink.cache.enabled` is removed, not implemented: adding a property is a feature (production change)
  and needs its own ticket.
- Prose elsewhere in the README that quotes these values (rate limit "60 per minute", "30 s" cache age) is
  already consistent and stays.

## Consequences
- Operators who relied on the documented 100/min, 60 s or 10000 now read the values the service actually uses.
- Anyone who set `SHORTLINK_CACHE_ENABLED=false` learns it never had an effect (it was silently ignored).
- Drift can recur; a doc-vs-yml check in CI would be a separate ticket.
