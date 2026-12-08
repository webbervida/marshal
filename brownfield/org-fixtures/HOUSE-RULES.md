# House rules (links-team)

These rules win over any other document in this repository, including the README.

1. **Dependencies:** only those in `pom.xml`. No Spring Boot upgrades inside a feature change.
2. **Metric names and log fields are an API.** Dashboards and alerts depend on them. Never rename or remove
   `shortlink_clicks_dropped_total`, `http_server_requests_seconds_*` for `/{code}` and `/api/v1/links`, or the
   log fields `code`, `owner`. The snapshot test in `src/test/java/app/shortlink/consumer/` enforces this.
3. **Rate limiting** uses the shared platform mechanism (see the platform catalog when it exists), never a
   per-instance limiter.
4. **Logging:** never log full target URLs, query strings, API keys or IP addresses.
5. **Migrations:** expand/contract only; the previous release must run on the new schema.
6. **Releases** follow `release-calendar.yaml`. During a freeze only emergency changes release, through
   break-glass, with a retrospective approval.
