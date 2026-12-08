# 0009: LinkService becomes a facade over five focused domain services

## Context
URL-302: `LinkService` has grown to 260 lines (the limit for domain classes is 250). It mixes five concerns: creation, validation,
resolution, owner admin and stats. Existing tests build it with its 6- and 7-arg constructors. They also use
`MAX_CODE_ATTEMPTS` and package-visible `requestHash`, and `@MockitoBean LinkService` in the web tests. Controllers and
`DomainConfig` depend on it, and no existing test may be edited.

## Decision
- Add `LinkValidationService`, `LinkCreationService`, `LinkResolutionService`, `LinkAdminService` and `LinkAnalyticsService`
  (plain Java, `app.shortlink.domain`). Each one's public methods belong to a single responsibility.
- `LinkService` keeps its full public and package-visible API. Its constructors only build the five services from the
  ports they receive, so `DomainConfig` and every test call site stay unchanged. Each method is a one-line delegation.
  Constants are aliases of the service constants, and `requestHash` delegates to `LinkValidationService.requestHash`.
- The ownership check (404 unknown, 403 other owner) lives only in `LinkAdminService.get`. `LinkAnalyticsService`
  calls it rather than duplicating it.
- URL and alias normalization move to `LinkValidationService` with the expiresAt and Idempotency-Key rules, so the
  creation service only orchestrates replay, insert and code retry.
- The new services are not Spring beans, and no controller is pointed at them. The services are wired inside the
  facade, not in `config`.

## Consequences
- The API, schema, config and metrics do not change. ADR 0001 (evict on disable) and ADR 0008 (check order) still hold
  and now live in `LinkAdminService` and `LinkResolutionService`.
- The facade constructor does wiring, a little like a factory. This is accepted so the 6- and 7-arg signatures can stay.
  A later change can inject the services through `DomainConfig` and retire the facade.
- PIT mutants move with the code and are still killed by `LinkServiceTest` through the facade. Delegation lines add a
  few mutants (for example removed calls and null returns) that existing tests kill. New per-service unit tests in new
  files keep the percentage at or above the baseline.
