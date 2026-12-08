# shortlink: design (current: URL-304 config docs + domain mutation score; base: URL-101, URL-301..303)
Contract: `api/openapi.yaml` (unchanged by URL-304). ADRs `docs/adr/0001..0016` (URL-304: 0015, 0016). Packages: CONVENTIONS.md.

## URL-304 scope
Two parts, **no production change** (REQ-007: `src/main/**` incl. `application.yml` byte-identical; `api/openapi.yaml`,
`pom.xml` and `src/test/java/app/shortlink/contract/**` untouched):
- **A. Docs (REQ-001..003, ADR 0015)**: README "## Configuration" lists exactly the leaf keys of `application.yml`, once each,
  with the yml value. The yml is the source of truth; the README is fixed, not the yml.
- **B. Tests (REQ-004..006, ADR 0016)**: PIT mutation score of `app.shortlink.domain.*` +>= 2 pp over a baseline run on the
  unchanged tree, from new/extended domain unit tests; equivalent survivors listed in `src/test/resources/equivalent-mutants.md`.

## Components and packages
Unchanged (see CONVENTIONS.md and ADR 0009). `domain` stays Spring-free; it is the only PIT target. New tests live in
`src/test/java/app/shortlink/domain/` (same package, so package-private members such as `UrlPolicy.isValidPort`,
`CodeGenerator(RandomGenerator)`, `CampaignPolicy.FORMAT_MESSAGE` are reachable without touching `src/main`).

## Data model and migrations
Unchanged. Tables: `api_key`, `link` (+nullable `campaign`), `idempotency_key`, `click`, `visitor_salt`, `rate_limit_bucket`,
`app_info`. Indexes: `link_owner_idx`, `link_owner_campaign_idx` (V7), `click_code_time_idx` (restored upstream by V5_1; the V8
named in ADR 0014 was never shipped). **No Flyway migration in URL-304**; expand/contract rules (HOUSE-RULES 5) are not exercised.

## Request flows (unchanged; listed so reviewers can confirm nothing moves)
- Create: `RateLimitInterceptor` (shared Postgres bucket, 60/min/owner) -> `LinkController` -> `LinkService` -> validation ->
  `JdbcLinkStore` -> `link`, `idempotency_key`. 201/200 replay/4xx/503 as in openapi.yaml.
- Redirect: `GET /{code}` -> `CachedRedirectLookup` (Caffeine, ttl 30s, max 100000) -> `LinkResolutionService` -> 302/404/410.
- Click capture: `ClickCapture` -> bounded `ClickQueue` (10000) -> `ClickBatchWriter` (batches of <= 500, poll <= 1 s) -> `click`.
- Stats: `StatsController`/`CampaignController` -> domain services -> `JdbcClickStatsQuery`/`JdbcCampaignStatsQuery`.

## Caching, rate limiting, failure behaviour
Unchanged (ADR 0001, 0002, 0003). DB down: owner API 503, cached redirects keep serving until 30 s after load, uncached 503.
Queue full: click dropped, `shortlink_clicks_dropped_total` rises. No metric or log field changes (HOUSE-RULES 2, 4).
The README values corrected in part A are exactly the ones these behaviours already use (30 s TTL, 100000 entries, 60/min).

## Part A: README "## Configuration" edits (README.md only; no other section changes)
"Application properties" table, in place, keeping row order of the yml:
| Row | Change |
|---|---|
| `shortlink.rate-limit.creations-per-minute` | `100` -> `60` |
| `shortlink.cache.redirect-ttl` | `60s` -> `30s` (meaning text unchanged) |
| `shortlink.cache.enabled` | **delete row** (not in yml, not in `ShortlinkProperties`, never read; ADR 0015) |
| `shortlink.cache.max-size` | `10000` -> `100000` |
| `shortlink.clicks.batch-size` | **add** after `queue-capacity`: `500` / "Maximum clicks written to the database in one batch, per instance. Zero or less means 500." (from `AnalyticsConfig`, `ClickBatchWriter`) |

Resulting checklist, 26 rows total, each a backticked full leaf path in column 1 and the literal yml value in column 2
(empty string written `empty`; `${DB_URL:...}` placeholders verbatim):
- shortlink (10): `public-host`, `blocked-hosts`, `security.bootstrap-keys`, `rate-limit.creations-per-minute`,
  `cache.redirect-ttl`, `cache.max-size`, `clicks.queue-capacity`, `clicks.batch-size`, `clicks.flush-interval`, `features.campaigns`.
- framework (16, already correct in "Framework properties set in `application.yml`"): `spring.application.name`,
  `spring.threads.virtual.enabled`, `spring.datasource.{url,username,password}`, `spring.datasource.hikari.{connection-timeout,
  validation-timeout,maximum-pool-size}`, `spring.flyway.enabled`, `spring.flyway.postgresql.transactional-lock`,
  `spring.mvc.problemdetails.enabled`, `spring.web.error.path`, `server.shutdown`, `management.endpoints.web.exposure.include`,
  `management.endpoint.health.probes.enabled`, `logging.structured.format.console`.
No other table under "## Configuration" may have a backticked property path in column 1. Prose elsewhere ("60 per minute",
"30 s") already agrees and is not edited. The "Adding libraries" paragraph contradicts HOUSE-RULES 1 but is out of scope (ticket).

## Part B: mutation testing (src/test only)
1. **Baseline first.** `mvn -q org.pitest:pitest-maven:mutationCoverage` on the untouched tree, local Postgres up (PIT runs all
   `app.shortlink.*` tests, incl. `*HttpTest`). Keep `target/pit-reports/mutations.xml` + score as the baseline artifact.
2. **Pick targets** from baseline `SURVIVED`/`NO_COVERAGE` rows in `app.shortlink.domain`. Likely areas to check first (verify
   in the report; do not assume): `UrlPolicy.isValidPort` boundaries (`"0"`, `"00000"`, `"65535"`, `"65536"`, `"000001"`,
   6+ digits), `UrlPolicy` trailing-dot/`canonicalHost` and refused-subdomain paths; `ReferrerHost` (`sep <= 0`, `"://x"`,
   253/254-char hosts, trailing dot, userinfo, bracketed IPv6); `LinkStats.UserAgentCounts.total()` (MATH, only HTTP-covered);
   `OwnerId` blank/`toString`; `Link.isOwnedBy`/`withCampaign`; `CampaignPolicy.enabled()`/`visible`; `LinkValidationService`
   idempotency-key length 255/256; `LinkResolutionService` expiry exactly at `now` (fixed `Clock`); null-arg guards' messages.
3. **Write unit tests** (JUnit 5 + AssertJ, no Spring, fixed `Clock`, unique values): extend the existing `<Class>Test`, or add
   `OwnerIdTest`, `LinkTest`, `LinkStatsTest` for classes without one. Assert values and exception type + message.
4. **Re-run PIT** with the same command; require score >= baseline + 2 pp and at least one baseline survivor now `KILLED`.
   `mvn verify` green (Spotless, Error Prone, ArchUnit, all tests).
5. **Ledger** `src/test/resources/equivalent-mutants.md`: header (ticket, PIT version 1.30.2, default mutators), then one line per
   mutant still `SURVIVED` after the change and judged unkillable: `Class | method | line | mutator | reason`. Known example:
   `RateLimitedException | secondsToWait | 22 | ConditionalsBoundaryMutator (<= -> <) | nanos == 0 yields 0 s, raised to 1 by
   Math.max, same as the early return`. If none remain: "No equivalent mutants were identified." Never list a KILLED mutant.

## Risks
- Score noise: PIT `TIMED_OUT`/`MEMORY_ERROR` count as detected; run both baseline and after on the same machine and DB.
- `*HttpTest`s share one Postgres; new tests are unit tests, so they add no DB state or ordering coupling.
- Tests that pin current behaviour must not encode known bugs as desired (e.g. F21 `CUBOT` -> bot): assert only documented rules.

## Impact list
- src/main: **none** (`impact.yaml` `files: []`). api/openapi.yaml: none. pom.xml: none. Migrations: none.
- README.md: "## Configuration" -> "Application properties" table (4 row edits + 1 row added, per Part A).
- src/test/java/app/shortlink/domain/: new or extended `*Test` classes (Part B step 3).
- src/test/resources/equivalent-mutants.md: new.
- docs: this file, `impact.yaml`, ADR 0015, ADR 0016.

