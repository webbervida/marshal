# 0001 Local Caffeine cache for redirects, 30 s TTL

## Context
REQ-036 requires redirects to keep working for cached codes while Postgres is down; REQ-037 requires a
disable to take effect immediately. Only Caffeine is available (no Redis). Several instances may run.

## Decision
- `persistence/CachedRedirectLookup` wraps the JDBC lookup with a per-instance Caffeine cache:
  `expireAfterWrite(30s)`, `maximumSize(100000)`, ticker derived from the injected `Clock`.
- Cache the full `Link` snapshot (target, expiresAt, disabled, owner). Expiry is checked against the Clock on
  every hit, so a cached entry never extends a link's life.
- Misses (unknown codes) are not cached, so a new alias redirects immediately.
- `LinkService.disable` evicts the code locally after the DB update.
- DB down + cache miss -> 503 Problem Details. No serve-stale beyond the TTL.

## Consequences
- Other instances may still redirect a disabled link for up to 30 s. Accepted: the spec only requires local
  eviction; cross-instance invalidation (LISTEN/NOTIFY) can come later.
- Unknown codes always hit the database (a scan of random codes reaches Postgres; per-IP limiting is out of scope).
- The readiness probe must not include the `db` indicator, or pods would be pulled while cached redirects still work.
