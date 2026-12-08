# 0008: Expired links answer 410 link-expired; disabled takes precedence

## Context
URL-301: `GET /{code}` for an expired link answers 404 because `LinkService.resolve` throws `LinkNotFoundException`.
The README error table, URL-101 AC-4 and `api/openapi.yaml` all specify 410 `urn:shortlink:problem:link-expired`.
A link can be both disabled and expired; the response must be deterministic. Links are cached for up to 30 s (ADR 0001).

## Decision
- `resolve` throws `LinkGoneException(Reason.EXPIRED)` when `expiresAt <= clock.instant()`.
- Order of checks: unknown -> 404 not-found; disabled -> 410 link-disabled; expired -> 410 link-expired.
  Disabled wins because it is an explicit owner action and is what the owner API reports.
- Expiry is evaluated on every hit against the injected `Clock`, never at cache-load time, so the cache cannot
  extend or shorten a link's life (consistent with ADR 0001).
- An expired link still counts as "exists" for the owner API (GET/DELETE/stats unchanged).

## Consequences
- Clients can tell "never existed" (404) from "existed, now gone" (410); this reveals that a code once existed,
  which was already true for disabled links and is intended by the contract.
- No click is captured for an expired hit (resolve throws before capture), same as for disabled links.
- No schema, cache, API-shape or metric change; openapi.yaml stays as is.
