# Impact baseline (deterministic, computed by the orchestrator from the code)

Starting point for the architect; not a decision. Scored against the files that actually change.

## Candidate files

- `src/main/java/app/shortlink/api/RedirectController.java`: mentions 'problem'; serves GET /{code} named in the ticket
- `src/main/java/app/shortlink/common/ApiExceptionHandler.java`: mentions 'expired'; mentions 'problem'; mentions 'retry'
- `src/main/java/app/shortlink/common/ProblemErrorController.java`: RedirectController calls ProblemErrorController for GET /{code}; mentions 'problem'
- `src/main/java/app/shortlink/domain/ClickCapture.java`: RedirectController calls ClickCapture for GET /{code}
- `src/main/java/app/shortlink/domain/LinkService.java`: RedirectController calls LinkService for GET /{code}; mentions 'expiresat'
- `src/main/java/app/shortlink/domain/RateLimitedException.java`: mentions 'creation'; mentions 'retry'
- `src/main/java/app/shortlink/persistence/JdbcLinkStore.java`: mentions 'committed'; mentions 'expiresat'

## HTTP routes by controller

- `src/main/java/app/shortlink/api/LinkController.java`: GET /api/v1/links/{code}, DELETE /api/v1/links/{code}
- `src/main/java/app/shortlink/api/RedirectController.java`: GET /{code}
- `src/main/java/app/shortlink/api/StatsController.java`: GET /api/v1/links/{code}/stats

## Tables and the migrations that create them

- `api_key`: src/main/resources/db/migration/V2__links_and_keys.sql
- `app_info`: src/main/resources/db/migration/V1__baseline.sql
- `click`: src/main/resources/db/migration/V3__clicks.sql
- `idempotency_key`: src/main/resources/db/migration/V2__links_and_keys.sql
- `link`: src/main/resources/db/migration/V2__links_and_keys.sql
- `rate_limit_bucket`: src/main/resources/db/migration/V4__rate_limit.sql
- `visitor_salt`: src/main/resources/db/migration/V3__clicks.sql

## Package dependencies

- `app.shortlink.analytics` -> app.shortlink.domain
- `app.shortlink.api` -> app.shortlink.common, app.shortlink.domain, app.shortlink.security
- `app.shortlink.common` -> app.shortlink.domain
- `app.shortlink.config` -> app.shortlink.analytics, app.shortlink.api, app.shortlink.domain, app.shortlink.persistence
- `app.shortlink.persistence` -> app.shortlink.domain
- `app.shortlink.security` -> app.shortlink.domain
