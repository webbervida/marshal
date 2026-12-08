# 0002 Per-owner creation rate limit with Bucket4j on Postgres

## Context
REQ-038/039: 60 creations per minute per owner, shared across instances, 429 + Retry-After. Q5: every
authenticated POST counts (replays and 400s included); 401s do not. pom.xml already has bucket4j-postgresql.

## Decision
- `persistence/PostgresCreationRateLimiter` implements the domain port `CreationRateLimiter` with Bucket4j's
  select-for-update PostgreSQL proxy manager on table `rate_limit_bucket(id TEXT PK, state BYTEA, expires_at BIGINT)`
  (migration V4), key = owner.
- Bandwidth: capacity N (`shortlink.rate-limit.creations-per-minute`, default 60), `refillIntervally(N, 1 min)`,
  so it behaves as a fixed window and `Retry-After` = ceil(nanos to refill / 1e9), at least 1.
- Enforced in `api/RateLimitInterceptor.preHandle`: it runs after the security filter (so the owner is known and 401s
  never count) and before `@RequestBody` binding (so malformed bodies count). It throws `RateLimitedException`,
  which `ApiExceptionHandler` turns into 429 Problem Details.
- Limiter failure (DB down) fails closed with 503; creation needs the DB anyway.

## Consequences
- Adds one row lock and round-trip per POST; fine at 60/min/owner.
- Bucket4j uses system time, not the injected Clock; rate-limit tests use real time (61 fast requests).
- Expired bucket rows are not purged yet (one row per owner, small).
