# 0007 Unauthenticated health and metrics endpoints

## Context
REQ-040 requires liveness and readiness without an API key. REQ-029 checks
`GET /actuator/metrics/shortlink.clicks.dropped -> 200`. API keys identify link owners, not operators, so they are
the wrong credential for ops endpoints. The scaffold denies everything not explicitly opened.

## Decision
- permitAll: `/actuator/health/**`, `GET /actuator/metrics/**`, `GET /actuator/prometheus`. `info` stays denied.
- Health probes keep Boot's default groups (liveness = livenessState, readiness = readinessState); `db` is not
  added to readiness (see ADR 0001).
- Metric tags must not carry user data: `http.server.requests` uses the templated `uri` (`/{code}`), and no custom
  metric is tagged with code, owner, IP, or url.

## Consequences
- Anyone who can reach the app can read operational metrics. Production should expose management on a separate
  port/network (`management.server.port`), proposed as a follow-up. The routes stay the same, so tests are unaffected.
