# 0010: Campaigns behind a runtime flag checked in the domain (URL-303)

## Context
REQ-006..009: `shortlink.features.campaigns` (default false). Off: a create carrying `campaign` -> 400, the campaign
stats route -> 404, and no response carries `campaign`. On: the stats route is owner-only (401 without key).
`ShortlinkProperties` is built with its 6-arg constructor in an existing test, and `LinkController`'s
constructor is fixed by three `@WebMvcTest` slices; none of those tests may be edited.

## Decision
- New record `config/FeatureProperties` bound to `shortlink.features` (`boolean campaigns`, default false in
  application.yml). `ShortlinkProperties` is not touched, so its canonical constructor stays.
- New domain `CampaignPolicy(boolean enabled)`: `forCreate(raw)` (null -> null; off + non-null -> 400; on ->
  `^[A-Za-z0-9_-]{1,64}$` via `String.matches`, so a trailing newline fails), `requireValid(path)`,
  `visible(Link)` (off -> link without campaign). Built once in `DomainConfig` and passed to the domain services.
- The route `GET /api/v1/campaigns/{campaign}/stats` is always mapped and always behind the API-key filter. Off ->
  `FeatureDisabledException` -> 404 `urn:shortlink:problem:not-found` (same body as any unknown route).
  Check order: 401 -> 404 (flag) -> 400 (format) -> query.
- Not `@ConditionalOnProperty`: an unmapped route would skip the 401-first rule and could not be unit-tested.

## Consequences
- Turning the flag off after campaigns were stored hides them (reads mask, create rejects, stats 404); the data
  stays and reappears when the flag is turned back on. No migration is needed to roll back.
- Flag changes need a restart (properties bound at startup), same as every other `shortlink.*` property.
- Without a key the route answers 401 even when the flag is off; this is consistent with the owner API.
