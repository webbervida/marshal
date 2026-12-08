# 0012: Campaign is a column on link; campaign stats aggregate at query time

## Context
REQ-004: per caller and campaign, totalClicks, clicksByDay and links[{code,totalClicks}] ordered by code.
Clicks are written in batches without a FK (ADR 0003). The `click_code_time_idx` index was dropped by V5.
ADR 0009 keeps its five services inside the `LinkService` facade and out of `DomainConfig`.

## Decision
- `link.campaign TEXT COLLATE "C" NULL` (V6) with a `CHECK ... NOT VALID` format constraint (no table scan);
  partial index `link_owner_campaign_idx (owner, campaign) WHERE campaign IS NOT NULL` built CONCURRENTLY in V7.
- Clicks are not denormalized: `JdbcCampaignStatsQuery` (analytics) joins `link` (filtered by owner + campaign)
  to `click` on code, in one read-only REPEATABLE READ transaction, so the sum over links, the sum over days and
  totalClicks agree. Links with 0 clicks, disabled or expired links are listed.
- No cache: the answer must show clicks within 5 s, like per-link stats.
- `CampaignStatsService` is a new plain domain service built as a bean in `DomainConfig`, not a sixth service
  behind the facade: it shares no state with link creation, and ADR 0009 names this as the direction to take.

## Consequences
- A campaign rename or move is a plain `UPDATE link` and needs no click backfill.
- Cost per request is bounded by the campaign's own clicks, not the whole click table. V8 restores an index on
  `click(code, clicked_at)` (ADR 0014, which supersedes the earlier "separate ticket" note here), and the join
  reaches `click` only through it.
- `links` is unpaginated; a campaign with very many links returns a large body. Pagination would be additive.
