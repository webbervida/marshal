# 0014: Restore an index on click(code, clicked_at) for campaign stats

## Context
V5 dropped `click_code_time_idx` because click inserts were slow in load testing. Without it, campaign stats
(ADR 0012) and per-link stats run a sequential scan of `click` on every request, and that cost grows with all
clicks ever recorded. CI review rejected the design while it still scanned `click`. Clicks are written off the
redirect path by `ClickBatchWriter` in batches of up to 500 per second per instance (ADR 0003).

## Decision
- `V8__click_code_clicked_at_idx.sql` (own file, first line `-- flyway:executeInTransaction=false`):
  `CREATE INDEX CONCURRENTLY IF NOT EXISTS click_code_clicked_at_idx ON click (code, clicked_at);`
  This uses a new name, so V5's `DROP INDEX IF EXISTS click_code_time_idx` stays meaningful and is not edited.
- Campaign stats queries are written so the planner can use it: they drive from `link_owner_campaign_idx`
  (owner, campaign) and reach `click` only through `c.code = l.code`. They count `c.clicked_at` instead of
  `c.id`, so both aggregates are Index Only Scans (click is append-only, so the visibility map stays current).
- This partly supersedes ADR 0012's consequence "restoring an index is a separate ticket".

## Consequences
- Each batched insert also maintains one more btree. This runs on the batch-writer thread, never on a redirect.
  If inserts fall behind, the queue fills and `shortlink.clicks.dropped` rises, which existing alerts watch.
  The PR load test compares that counter before and after V8.
- Per-link stats (`JdbcClickStatsQuery`, `WHERE code = :code`) gets the same index for free, with no code change.
- If V8 fails partway, it leaves an INVALID index. The runbook is: `DROP INDEX CONCURRENTLY`, then `flyway repair`, then re-run.
- Rollback: the previous app does not use the index. Dropping it later would be a separate contract-phase migration.
