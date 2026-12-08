# URL-101 shortlink: design
Contract: `api/openapi.yaml`. Decisions: `docs/adr/0001..0007`. Package rules: CONVENTIONS.md (ArchUnit-enforced).

## Components and packages
| Package | New pieces |
|---|---|
| `domain` | `Link`, `OwnerId`, `CreateLinkCommand`, `LinkService` (create/list/get/disable), `UrlPolicy` (validate + punycode normalize), `AliasPolicy`, `CodeGenerator` (SecureRandom, 7×[A-Za-z0-9]), `RedirectService`, `ClickCapture` + `ClickEvent`, `UserAgentClassifier`/`UserAgentClass`, `ReferrerHost`, `VisitorHasher`, `StatsService`/`LinkStats`, `Sha256`; exceptions `InvalidInputException`, `LinkNotFoundException`, `NotOwnerException`, `LinkGoneException(reason)`, `AliasTakenException`, `IdempotencyConflictException`, `RateLimitedException(retryAfterSeconds)`; ports `LinkStore`, `RedirectLookup`, `ApiKeyStore`, `CreationRateLimiter`, `ClickSink`, `DailySaltSource`, `ClickStatsQuery` |
| `api` | `LinkController` (/api/v1/links/**), `RedirectController` (GET /{code}), records `CreateLinkRequest`, `LinkResponse`, `LinkDetailsResponse`, `LinkListResponse`, `StatsResponse`; `RateLimitInterceptor` |
| `security` | `SecurityConfig` (change), `ApiKeyAuthenticationFilter`, `ProblemAuthenticationEntryPoint`, `CurrentOwner` |
| `persistence` | `JdbcLinkStore` (links + idempotency, one tx), `CachedRedirectLookup` (Caffeine), `JdbcApiKeyStore`, `PostgresCreationRateLimiter` (Bucket4j) |
| `analytics` | `ClickQueue` (`ClickSink`, bounded, counter), `ClickBatchWriter` (SmartLifecycle thread), `JdbcClickRepository`, `JdbcClickStatsQuery`, `PostgresDailySaltSource` |
| `config` | `ShortlinkProperties` record, `DomainConfig` (wires plain domain services as beans), `WebConfig` (registers interceptor), `RateLimitConfig` (Bucket4j proxy manager), `ApiKeyBootstrap` (ApplicationRunner) |
| `common` | `ApiExceptionHandler` (change): one handler per domain exception + `DataAccessException` -> 503 |

Domain stays Spring-free; services are plain classes built in `DomainConfig`. Controllers call domain services only.

## Data model (Flyway, expand-only; all tables new, so plain `CREATE INDEX` on empty tables is allowed)
`V2__links_and_keys.sql`
- `api_key(key_hash CHAR(64) PK, owner TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now())` - SHA-256 hex only (REQ-041).
- `link(code TEXT COLLATE "C" PK, owner TEXT NOT NULL, target_url TEXT NOT NULL CHECK (length(target_url) <= 2048),
  expires_at TIMESTAMPTZ NULL, disabled BOOLEAN NOT NULL DEFAULT false, created_at TIMESTAMPTZ NOT NULL)`;
  index `link_owner_idx(owner, created_at)`. PK is case-sensitive and global (aliases + generated codes share it).
- `idempotency_key(owner TEXT, idem_key TEXT, request_hash CHAR(64) NOT NULL, link_code TEXT NOT NULL REFERENCES link(code),
  created_at TIMESTAMPTZ NOT NULL, PRIMARY KEY(owner, idem_key))`.

`V3__clicks.sql`
- `click(id BIGSERIAL PK, code TEXT NOT NULL, clicked_at TIMESTAMPTZ NOT NULL, referrer_host TEXT NULL,
  ua_class TEXT NOT NULL CHECK (ua_class IN ('browser','bot','other')), visitor_hash CHAR(64) NOT NULL)`;
  index `click_code_time_idx(code, clicked_at)`. No FK to `link` (cheap batch inserts; links are never deleted).
  No IP column, no query string anywhere (REQ-031).
- `visitor_salt(day DATE PK, salt CHAR(64) NOT NULL)`.

`V4__rate_limit.sql`: `rate_limit_bucket(id TEXT PK, state BYTEA, expires_at BIGINT)` (Bucket4j PostgreSQL schema, String key).
Later index additions on `click` go in their own `CREATE INDEX CONCURRENTLY` migration.

## Request flows
**Auth** (all `/api/v1/links/**`): `ApiKeyAuthenticationFilter` -> SHA-256(X-Api-Key) -> `ApiKeyStore.findOwner` ->
`Authentication(OwnerId)`. Missing/unknown -> 401 problem+json from the entry point (before any 404, REQ-026). DB error -> 503.
Bootstrap: `ApiKeyBootstrap` parses `shortlink.security.bootstrap-keys` (`owner:key,...`) and upserts hashes at startup.

**Create** `POST /api/v1/links`:
1. `RateLimitInterceptor.preHandle` (runs after auth, before body binding, so 400s and replays count, 401s don't):
   `CreationRateLimiter.tryConsume(owner)`; refused -> `RateLimitedException` -> 429 + `Retry-After` = ceil(nanosToRefill/1e9), min 1.
2. Bind `CreateLinkRequest(String url, String alias, String expiresAt)` (strings, so parse errors are ours -> 400; bad JSON -> 400 via `ResponseEntityExceptionHandler`).
3. `LinkService.create(owner, cmd, idemKey)`: `UrlPolicy` (present; <= 2048 chars before and after normalizing; absolute http/https;
   no userinfo; host -> `IDN.toASCII` lower-case; host != public-host / blocked hosts and not `*.` subdomain, label-boundary match);
   `AliasPolicy` (`^[A-Za-z0-9_-]{3,32}$`, reserved words case-insensitive); expiresAt `Instant.parse`, must be > `clock.instant()`. Any failure -> 400.
4. requestHash = SHA-256(normalizedUrl | alias | expiresAt). With Idempotency-Key (<= 255 chars): stored row with same hash -> 200 + stored link; different hash -> 409.
5. Insert in one transaction (`LinkStore.create`): `INSERT ... ON CONFLICT (code) DO NOTHING`; alias conflict -> 409 alias-taken;
   generated-code conflict -> new code, max 5 tries (then 503). Then insert idempotency row; if a concurrent request won the PK, roll back and re-run step 4.
6. 201 `{code, url (normalized), expiresAt|null}` + `Location: /api/v1/links/{code}`.

**Redirect** `GET /{code}` (public): `RedirectService.resolve(code)` -> `RedirectLookup` (Caffeine, 30 s TTL, misses not cached) ->
unknown 404; disabled 410 `link-disabled`; `expiresAt <= clock.instant()` 410 `link-expired` (checked on every hit, so caching never extends life).
302 with `Location` = stored normalized url, `Cache-Control: private, no-store` set explicitly on the `ResponseEntity`
(Spring Security's cache header writer skips when the header exists; covered by a test). Then click capture (below), never throwing.

**Click capture** (request thread, CPU-only, no I/O): `ClickCapture.capture(code, remoteAddr, Referer, User-Agent)` ->
`ClickEvent(code, clock.instant(), ReferrerHost.of(referer) /*host only, lower-case, null if absent/unparseable*/,
UserAgentClassifier.classify(ua), VisitorHasher.hash(ip, DailySaltSource.saltFor(utcDate)))`. Hash = hex SHA-256(UTF-8(ip + saltHex)).
Raw IP never leaves this call. `ClickSink.offer` -> `ArrayBlockingQueue.offer` (non-blocking); false -> `shortlink.clicks.dropped`++.
Any exception (e.g. salt not loaded) -> counter++, swallowed. Client IP = `request.getRemoteAddr()`.

**Batch writer**: one virtual thread loops `poll(flush-interval)` + `drainTo(batch, batch-size)` -> `JdbcClickRepository.insertBatch`
(`NamedParameterJdbcTemplate.batchUpdate`). Flush at <= 1 s keeps stats within 5 s (REQ-035). Write failure -> counter += batch size,
WARN with count only. Graceful stop drains the queue once.

**Salt**: `PostgresDailySaltSource` keeps today's and tomorrow's salt in memory, loaded at startup and refreshed by a scheduled task
(`INSERT ... ON CONFLICT (day) DO NOTHING` then `SELECT`), so all instances share the salt and the request thread never hits the DB.

**Owner API**: `GET /api/v1/links` -> `LinkStore.findByOwner` (DB, not cache). `GET/DELETE /{code}`, `GET /{code}/stats` ->
`LinkStore.find(code)`: absent 404, other owner 403 (`NotOwnerException`). DELETE -> `UPDATE link SET disabled=true` then
`RedirectLookup.evict(code)` -> 204 (idempotent).

**Stats**: `JdbcClickStatsQuery` over `click WHERE code=?`: total; counts by `ua_class` (missing classes = 0);
`(clicked_at AT TIME ZONE 'UTC')::date` group by -> clicks and `COUNT(DISTINCT visitor_hash)`, ORDER BY date ASC;
top referrers `WHERE referrer_host IS NOT NULL GROUP BY host ORDER BY count DESC, host ASC LIMIT 5`. Dates rendered `yyyy-MM-dd`.

## Caching (ADR 0001)
Caffeine per instance, `expireAfterWrite(shortlink.cache.redirect-ttl=30s)`, `maximumSize(100000)`, ticker from injected `Clock` for tests.
Value = `Link` snapshot. Local eviction on disable; other instances may serve a disabled link for <= 30 s.

## Rate limiting (ADR 0002)
Bucket4j `PostgreSQLSelectForUpdateBasedProxyManager` on `rate_limit_bucket`, key = owner; bandwidth capacity 60, `refillIntervally(60, 1 min)`
(fixed window). Shared across instances via row lock. Limiter DB failure -> 503 (fail closed; creation needs the DB anyway).

## Failure behaviour
- DB down: redirect cache hit -> 302; miss -> 503 `urn:shortlink:problem:unavailable` (Hikari timeout 2 s). Owner API/auth/limiter -> 503.
  Clicks: writer batches fail -> dropped + counted. Readiness probe keeps the default group (no `db`), so pods keep serving cached redirects.
- Queue full: click dropped, counter incremented, redirect unaffected (ADR 0003, at-most-once).
- Logs: never the X-Api-Key, IP, Referer, target url, or request query string; exception handler details carry no request data.

## Configuration (`ShortlinkProperties`, defaults in application.yml, documented in README "Configuration")
`shortlink.public-host=localhost`, `shortlink.blocked-hosts=bit.ly,tinyurl.com,t.co,goo.gl,ow.ly`, `shortlink.security.bootstrap-keys=""`,
`shortlink.rate-limit.creations-per-minute=60`, `shortlink.cache.redirect-ttl=30s`, `shortlink.cache.max-size=100000`,
`shortlink.clicks.queue-capacity=10000`, `shortlink.clicks.batch-size=500`, `shortlink.clicks.flush-interval=1s`.

## Security config (change)
permitAll: `GET /{code}` (single segment), `/api/v1/ping`, `/actuator/health/**`, `GET /actuator/metrics/**`, `/actuator/prometheus` (ADR 0007);
authenticated: `/api/v1/links/**`; everything else denyAll. Filter added before `AnonymousAuthenticationFilter`.

## Impact list
- Add `domain/*` (types listed above), `api/LinkController`, `api/RedirectController`, `api/RateLimitInterceptor`, `api/*Request|*Response` records.
- Add `security/ApiKeyAuthenticationFilter`, `security/ProblemAuthenticationEntryPoint`, `security/CurrentOwner`; change `security/SecurityConfig`.
- Add `persistence/JdbcLinkStore`, `CachedRedirectLookup`, `JdbcApiKeyStore`, `PostgresCreationRateLimiter`.
- Add `analytics/ClickQueue`, `ClickBatchWriter`, `JdbcClickRepository`, `JdbcClickStatsQuery`, `PostgresDailySaltSource`.
- Add `config/ShortlinkProperties`, `DomainConfig`, `WebConfig`, `RateLimitConfig`, `ApiKeyBootstrap`; change `common/ApiExceptionHandler`.
- Add `db/migration/V2__links_and_keys.sql`, `V3__clicks.sql`, `V4__rate_limit.sql`; change `application.yml`; add `README.md` (Configuration).
- Tests: unit per domain class, `*WebTest` for controllers + security, `*HttpTest` per AC; ArchUnit unchanged.
