# shortlink

> Written against the code in `src/` (ticket URL-101). Examples were checked by reading the code and some of its
> tests; they were not run, and sample values are illustrative. Notes marked **Known issue** cite
> `review/findings.yaml`.
>
> The URL-101 spec's clarifications Q1–Q5 are accepted defaults: no human answered them.
>
> Text about campaigns (ticket URL-303) was checked by reading the merged code, `application.yml`, the migrations
> and `api/openapi.yaml`, including the upstream migration [V5_1](#database-migrations). Its examples were not run
> either. The URL-303 spec's clarifications Q1–Q4 are also accepted defaults that no human answered.

## What it does

shortlink is a URL shortener with click analytics. An owner, identified by an API key, can:

- create short links, optionally with a custom alias and an expiry time;
- list, read and disable their own links;
- read click statistics for their own links;
- with the [campaigns feature](#campaigns) on (off by default), tag links with a campaign and read statistics across
  their own links in it.

Anyone can follow a short link: `GET /{code}` redirects to the target.

### Link rules

| Item | Rule |
|---|---|
| `url` | Required. Absolute `http` or `https`, at most 2048 characters both as submitted and after normalizing, no userinfo (`user@` or `user:pass@`). A port, if given, must be 1–65535. |
| Normalizing | Scheme and host are lower-cased, the host is converted to punycode, and non-ASCII characters in path, query and fragment are percent-encoded (UTF-8). This normalized URL is what create, read, list and the redirect `Location` show. |
| Host characters | After conversion, a DNS-style name (underscores allowed), an IPv4 address or a bracketed IPv6 literal. Hosts containing `ß`, `ẞ`, `ς`, ZWJ or ZWNJ are refused. |
| Refused hosts | The service's own host (`shortlink.public-host`) and known shorteners (`shortlink.blocked-hosts`), including their subdomains, ignoring case and trailing dots. Matching is on whole labels (`notbit.ly` is allowed) and by name only: with the default `localhost`, `http://127.0.0.1/` is accepted. |
| `alias` | Optional. 3–32 characters of `[A-Za-z0-9_-]`, case-sensitive. Becomes the code. |
| Reserved aliases | `api`, `admin`, `actuator`, `health`, `static`, `assets`, in any letter case. |
| Generated code | Without an alias: 7 characters of `[A-Za-z0-9]` from `SecureRandom`. A collision is retried, up to 5 attempts. |
| `expiresAt` | Optional ISO-8601 instant, strictly later than now, between years 0001 and 9999. Truncated to microseconds and returned in UTC; `null` when not set. |

**Known issue (F17, found by inspection):** some characters newer than the IDNA2003 tables may be converted to a
different host than a browser would derive.

### Campaigns

The feature is controlled by [`shortlink.features.campaigns`](#configuration), default `false`.

| Item | Rule with the flag on |
|---|---|
| `campaign` | Optional when creating a link. 1–64 ASCII characters of `[A-Za-z0-9_-]`; any other string, including `""`, answers `400`. `null` is the same as leaving it out. |
| Case | Case-sensitive exact match: `Spring` and `spring` are different campaigns. Stored and returned exactly as sent. |
| Reads | Create, idempotent replay, list and single-link read return `campaign`. A link without one omits the property (no `null`). |
| Changes | A campaign is set only when the link is created. No route changes, removes or adds it afterwards. |
| Statistics | [`GET /api/v1/campaigns/{campaign}/stats`](#get-apiv1campaignscampaignstats) covers only the caller's own links. |

With the flag off, a create request with a non-null `campaign` is rejected with `400` and creates nothing, the
campaign stats route answers `404` to a valid key, and link and link-statistics responses contain no `campaign`
field. `"campaign": null` is accepted. Campaigns already stored stay in the database, are hidden from reads, and show
again when the flag is turned back on. Redirects and per-link statistics do not use campaigns.

### Clicks and privacy

- Each successful redirect (`302`) captures a click. Database writes happen in the background, and a capture or
  write failure never fails the redirect. `404` and `410` answers record nothing.
- Clicks go through a bounded in-memory queue and are written in batches. Delivery is at most once: dropped clicks
  are counted (see [Operations](#operations)) and not retried. Queued clicks are lost if the process is killed.
- Stored per click: code, timestamp, referrer **host only** (lower-case, without port or trailing dot), user-agent
  class and visitor hash.
- User-agent class: `bot` if the header contains a bot marker (such as `bot`, `crawl` or `spider`); otherwise
  `browser` if it starts with `Mozilla/` or `Opera/` and names a common browser or engine; otherwise `other`,
  including a missing header. **Known issue (F21, found by inspection):** a browser whose header merely contains
  `bot` (for example a `CUBOT` phone) counts as `bot`.
- Visitor hash: SHA-256 of the client address followed by a salt for the UTC day. The salt is 32 random bytes, kept
  in the `visitor_salt` table and shared by all instances. **Known issue (F11):** old salts are never deleted from
  the database, so anyone with database access could recover IPv4 addresses by brute force.
- The client address is the connection's remote address. `application.yml` configures no forwarded-header handling,
  so behind a proxy, visitors can all appear as the proxy.
- The click table holds no raw IP address and no query string. A link's target URL **is** stored as normalized,
  including any query string it has.
- Nothing deletes click data or `Idempotency-Key` records.
- API keys are stored only as SHA-256 hashes (unsalted, so use long random keys).

## API

Examples assume `http://localhost:8080` (Spring Boot's default port; `application.yml` sets none) and an API key in
`$API_KEY`. The API takes and returns JSON. There are no keys by default; register one at startup with
[`shortlink.security.bootstrap-keys`](#configuration), for example by setting the environment variable
`SHORTLINK_SECURITY_BOOTSTRAPKEYS="alice:$API_KEY"`.

| Route | API key | Purpose |
|---|---|---|
| [`POST /api/v1/links`](#post-apiv1links) | required | Create a link |
| [`GET /api/v1/links`](#get-apiv1links) | required | List your links |
| [`GET /api/v1/links/{code}`](#get-apiv1linkscode) | required | Read one link |
| [`DELETE /api/v1/links/{code}`](#delete-apiv1linkscode) | required | Disable a link |
| [`GET /api/v1/links/{code}/stats`](#get-apiv1linkscodestats) | required | Click statistics |
| [`GET /api/v1/campaigns/{campaign}/stats`](#get-apiv1campaignscampaignstats) | required | Campaign statistics (`404` unless the [campaigns flag](#campaigns) is on) |
| [`GET /{code}`](#get-code) | none | Redirect |
| [`GET /api/v1/ping`](#get-apiv1ping) | none | Scaffold example route |

Health and metrics routes are listed under [Operations](#operations). There is also an
[internal error path](#internal-error-path) that clients cannot call.

### Authentication and errors

Send the key in the `X-Api-Key` header. On the `/api/v1/links` routes:

- a missing or invalid key answers `401`, even if the code does not exist;
- another owner's link answers `403`;
- an unknown code, with a valid key, answers `404`.

Routes under `/api/v1/campaigns/` take the same header and answer `401` to a missing or invalid key, whether or not
the [campaigns flag](#campaigns) is on.

Errors are RFC 9457 Problem Details (`Content-Type: application/problem+json`) with `type`
`urn:shortlink:problem:<slug>`, `title` and `status`:

```json
{
  "type": "urn:shortlink:problem:unauthorized",
  "title": "Unauthorized",
  "status": 401,
  "detail": "A valid X-Api-Key header is required"
}
```

Errors rendered by Spring MVC may also carry `instance`, the request path. The error tables below give status, slug
and `detail`.

| Slug | Status | Title |
|---|---|---|
| `invalid-request` | 400 | Invalid request |
| `bad-request` | 400 | Bad request |
| `unauthorized` | 401 | Unauthorized |
| `forbidden` | 403 | Forbidden |
| `not-found` | 404 | Not found |
| `alias-taken` | 409 | Alias taken |
| `idempotency-conflict` | 409 | Idempotency-Key conflict |
| `link-expired` | 410 | Link expired |
| `link-disabled` | 410 | Link disabled |
| `rate-limited` | 429 | Too many requests |
| `internal-error` | 500 | Internal server error |
| `unavailable` | 503 | Service unavailable |

Errors generated by the framework or servlet container take their slug and title from the status, for example
`405 method-not-allowed` and `415 unsupported-media-type`; their titles may differ from the table. A route or
method that is not opened in the security configuration answers `403 forbidden` ("Access to this route is denied"),
with or without a key. This includes `HEAD /{code}` (**known issue** F22, found by inspection).

### `POST /api/v1/links`

Creates a link owned by the key's owner.

```bash
curl -i -X POST http://localhost:8080/api/v1/links \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: 5f0c2a9e-demo" \
  -d '{"url":"https://example.com/a","alias":"MyLink1","expiresAt":"2027-12-31T23:59:59Z"}'
```

Body: `url` (required), `alias` (optional), `expiresAt` (optional), `campaign` (optional; needs the
[campaigns flag](#campaigns)). The `Idempotency-Key` header is optional; it must not be blank and may be at most 255
characters.

`201 Created`, with `Location: /api/v1/links/MyLink1`:

```json
{"code": "MyLink1", "url": "https://example.com/a", "expiresAt": "2027-12-31T23:59:59Z"}
```

| Status | Slug | When and `detail` |
|---|---|---|
| `201` | | Link created. |
| `200` | | Replay: same owner, same `Idempotency-Key`, same request. Returns the stored link, without `Location`; nothing new is created. |
| `400` | `invalid-request` | Body missing or unreadable: "The request body is not valid JSON". |
| `400` | `invalid-request` | `url`: "url is required", "url must be at most 2048 characters", "url is not a valid absolute http or https url", "url must be an absolute http or https url", "url must have a host", "url must not contain userinfo", "url has an invalid host", "url has an invalid port (must be 1-65535)", "url host is not allowed (own host or a known url shortener)", or "url host contains a character that browsers and this service would resolve to different domains (e.g. 'ß', 'ς', ZWJ/ZWNJ)". |
| `400` | `invalid-request` | `alias`: "alias must be 3-32 characters of [A-Za-z0-9_-]" or "alias is a reserved word". |
| `400` | `invalid-request` | `expiresAt`: "expiresAt must be an ISO-8601 instant, e.g. 2026-12-31T23:59:59Z", "expiresAt must be between year 0001 and year 9999 (UTC)" or "expiresAt must be in the future". |
| `400` | `invalid-request` | `campaign`: "campaign must be 1-64 characters of [A-Za-z0-9_-]" (flag on) or "campaign is not enabled" (flag off, any non-null string). |
| `400` | `invalid-request` | "Idempotency-Key must not be blank" or "Idempotency-Key must be at most 255 characters". |
| `401` | `unauthorized` | "A valid X-Api-Key header is required". |
| `409` | `alias-taken` | The code is in use by any owner's link, including a disabled or expired one: "The alias is already taken". |
| `409` | `idempotency-conflict` | "The Idempotency-Key was already used with a different request body". |
| `415` | `unsupported-media-type` | The body is not sent as JSON. |
| `429` | `rate-limited` | "Too many link creations; retry later". `Retry-After` gives whole seconds (at least 1) to wait. |
| `500` | `internal-error` | "Unexpected error". See [When the database is down](#when-the-database-is-down). |
| `503` | `unavailable` | Database failure, or no free code after 5 attempts: "The service is temporarily unavailable". |

**Campaign:** with the [campaigns flag](#campaigns) on:

```bash
curl -i -X POST http://localhost:8080/api/v1/links \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{"url":"https://example.com/sale","alias":"SaleLink1","campaign":"spring_sale-2027"}'
```

`201 Created`, with `Location: /api/v1/links/SaleLink1`:

```json
{"code": "SaleLink1", "url": "https://example.com/sale", "expiresAt": null, "campaign": "spring_sale-2027"}
```

With the flag off, the same request answers `400`:

```json
{"type": "urn:shortlink:problem:invalid-request", "title": "Invalid request", "status": 400, "detail": "campaign is not enabled"}
```

When several fields are invalid, one error is reported, checked in this order: `url`, `alias`, `campaign`,
`expiresAt` format and range, `Idempotency-Key`. The "in the future" rule comes after the key lookup.

**Idempotency:** keys are scoped per owner. Two requests are the same when the normalized `url`, the `alias`, the
parsed `expiresAt` and the `campaign` match, so differences such as host letter case in the URL do not matter, but a
different campaign, including its letter case, answers `409 idempotency-conflict`. Input is validated before the key
is looked up, except the "in the future" rule: an identical replay after expiry still returns `200`. Only successful
creations are remembered. With the flag off, repeating a tagged request answers `400`, and reusing its key without
the `campaign` answers `409`.

**Rate limit:** 60 per minute per owner by default, shared across instances through Postgres. The whole allowance
refills once per one-minute interval. Every authenticated `POST /api/v1/links` that reaches the create handler
counts, including replays, rejected bodies and `415`. `401` requests do not count.

### `GET /api/v1/links`

Lists all of the caller's links, and no one else's, including disabled and expired ones. Ordered by creation time,
then code. There is no pagination.

```bash
curl -i http://localhost:8080/api/v1/links -H "X-Api-Key: $API_KEY"
```

`200 OK`:

```json
{
  "links": [
    {"code": "MyLink1", "url": "https://example.com/a", "expiresAt": "2027-12-31T23:59:59Z", "disabled": false},
    {"code": "aB3dE7x", "url": "https://xn--bcher-kva.example/x", "expiresAt": null, "disabled": true}
  ]
}
```

| Status | Slug | When and `detail` |
|---|---|---|
| `200` | | Success; `{"links": []}` if there are none. |
| `401` | `unauthorized` | "A valid X-Api-Key header is required". |
| `503` | `unavailable` | Database failure. |

With the [campaigns flag](#campaigns) on, an item for a tagged link also has `campaign`, for example:

```json
{"code": "SaleLink1", "url": "https://example.com/sale", "expiresAt": null, "disabled": false, "campaign": "spring_sale-2027"}
```

Other items omit it. With the flag off, no item has it.

### `GET /api/v1/links/{code}`

```bash
curl -i http://localhost:8080/api/v1/links/MyLink1 -H "X-Api-Key: $API_KEY"
```

`200 OK`:

```json
{"code": "MyLink1", "url": "https://example.com/a", "expiresAt": "2027-12-31T23:59:59Z", "disabled": false}
```

| Status | Slug | When and `detail` |
|---|---|---|
| `200` | | Success, including for a disabled (`disabled: true`) or expired link. |
| `401` | `unauthorized` | "A valid X-Api-Key header is required". |
| `403` | `forbidden` | "The link belongs to another owner". |
| `404` | `not-found` | "No link with this code". |
| `503` | `unavailable` | Database failure. |

With the [campaigns flag](#campaigns) on, a tagged link's `200` body also has `campaign`, for example
`"campaign": "spring_sale-2027"`; an untagged link omits it. With the flag off, it is never present.

### `DELETE /api/v1/links/{code}`

Disables the link. It can still be read through the owner API, and the redirect answers `410` (see
[several instances](#disabling-links-with-several-instances)). Repeating the call answers `204` again. No route
re-enables a link or deletes it.

```bash
curl -i -X DELETE http://localhost:8080/api/v1/links/MyLink1 -H "X-Api-Key: $API_KEY"
```

`204 No Content`, empty body.

| Status | Slug | When and `detail` |
|---|---|---|
| `204` | | Link disabled, or already disabled. |
| `401` | `unauthorized` | "A valid X-Api-Key header is required". |
| `403` | `forbidden` | "The link belongs to another owner". It is not changed. |
| `404` | `not-found` | "No link with this code". |
| `503` | `unavailable` | Database failure. |

### `GET /api/v1/links/{code}/stats`

```bash
curl -i http://localhost:8080/api/v1/links/MyLink1/stats -H "X-Api-Key: $API_KEY"
```

`200 OK` (`application/json`):

```json
{
  "code": "MyLink1",
  "totalClicks": 3,
  "clicksByDay": [{"date": "2026-12-02", "clicks": 1}, {"date": "2026-12-03", "clicks": 2}],
  "topReferrers": [{"host": "news.example.com", "clicks": 2}],
  "userAgents": {"browser": 2, "bot": 1, "other": 0},
  "uniqueVisitorsByDay": [{"date": "2026-12-02", "visitors": 1}, {"date": "2026-12-03", "visitors": 1}]
}
```

| Status | Slug | When and `detail` |
|---|---|---|
| `200` | | Success. |
| `401` | `unauthorized` | "A valid X-Api-Key header is required". |
| `403` | `forbidden` | "The link belongs to another owner". |
| `404` | `not-found` | "No link with this code". |
| `500` | `internal-error` | "Unexpected error". See [When the database is down](#when-the-database-is-down). |
| `503` | `unavailable` | Database failure. |

- Stats cover all stored clicks; there is no time-range parameter.
- Dates are UTC, `YYYY-MM-DD`. The per-day arrays are in ascending date order and list only days with clicks.
- `topReferrers` holds at most 5 hosts, most clicks first, equal counts by host name. Clicks without a usable
  `Referer` are left out of it but count in `totalClicks`.
- `uniqueVisitorsByDay` counts distinct visitor hashes per day.
- A link with no clicks returns `totalClicks: 0`, empty arrays and zero for all three user-agent classes.
- The writer flushes at least every second, so under normal operation new clicks appear within 5 seconds.

### `GET /api/v1/campaigns/{campaign}/stats`

Statistics over the caller's own links in one campaign. Requires an API key and the [campaigns flag](#campaigns).
The campaign in the path is matched case-sensitively.

```bash
curl -i http://localhost:8080/api/v1/campaigns/spring_sale-2027/stats -H "X-Api-Key: $API_KEY"
```

`200 OK`:

```json
{
  "campaign": "spring_sale-2027",
  "totalClicks": 5,
  "clicksByDay": [{"date": "2026-12-03", "clicks": 2}, {"date": "2026-12-04", "clicks": 3}],
  "links": [
    {"code": "SaleLink1", "totalClicks": 3},
    {"code": "SaleLink2", "totalClicks": 2},
    {"code": "SaleLink3", "totalClicks": 0}
  ]
}
```

| Status | Slug | When and `detail` |
|---|---|---|
| `200` | | Success. If the caller has no links in the campaign, even if other owners use the name: `totalClicks: 0`, `clicksByDay: []`, `links: []`. |
| `400` | `invalid-request` | Flag on, valid key, and the path campaign is not 1–64 characters of `[A-Za-z0-9_-]`: "campaign must be 1-64 characters of [A-Za-z0-9_-]". |
| `401` | `unauthorized` | Missing or invalid key, with the flag on or off: "A valid X-Api-Key header is required". |
| `404` | `not-found` | Flag off, with a valid key, whatever the path campaign: "Not found". |
| `503` | `unavailable` | Database failure. |

The checks run in this order: key (`401`), flag (`404`), campaign format (`400`).

- `campaign` echoes the path value.
- `totalClicks` counts all stored clicks on the caller's links in the campaign; there is no time-range parameter.
  Other owners' links and clicks, untagged links and other campaigns are excluded.
- `clicksByDay` has the same shape as in [link statistics](#get-apiv1linkscodestats): `date` is a UTC `YYYY-MM-DD`
  day, ascending, only days with clicks. The `clicks` values sum to `totalClicks`.
- `links` has one `{code, totalClicks}` element per link of the caller in the campaign, including disabled and
  expired links and links without clicks. It is ordered by `code` in the database's `C` collation (for ASCII codes:
  `-`, digits, upper case, `_`, lower case) and is not paginated.
- Both counts are read in one read-only `REPEATABLE READ` transaction, so they agree with each other. Results are not
  cached, and new clicks appear as in link statistics.
- The route is not rate limited.

### `GET /{code}`

Public redirect. No API key.

```bash
curl -i http://localhost:8080/MyLink1
```

`302 Found`:

```http
HTTP/1.1 302
Location: https://example.com/a
Cache-Control: private, no-store
```

| Status | Slug | When and `detail` |
|---|---|---|
| `302` | | Redirect to the normalized target URL. Empty body. |
| `404` | `not-found` | "No link with this code". |
| `410` | `link-disabled` | "This link has been disabled". Takes precedence over expiry. |
| `410` | `link-expired` | "This link has expired" (`expiresAt` is now or earlier). |
| `503` | `unavailable` | The code is not cached and the database fails. |

### `GET /api/v1/ping`

An example route from the scaffold with no shortener logic.

```bash
curl -i "http://localhost:8080/api/v1/ping?echo=hello"
```

`200 OK` (`time` is the current instant):

```json
{"status": "ok", "echo": "hello", "time": "2026-12-03T12:00:00Z"}
```

| Status | When |
|---|---|
| `200` | Success. `echo` is optional. |
| `400` | `echo` is longer than 64 characters. Problem Details with `type` `urn:shortlink:problem:bad-request`, `title` `Bad request`, `detail` `echo must be at most 64 characters`. |

### Internal error path

`/_internal/error` (`spring.web.error.path`) renders errors raised outside the controllers' exception handling, such
as a request rejected by the security firewall (`400 bad-request`). It is not a public route; calling it directly is
denied:

```bash
curl -i http://localhost:8080/_internal/error
```

| Status | Slug | When |
|---|---|---|
| `403` | `forbidden` | Any direct request. |

## Configuration

### Application properties

| Property | Default | Meaning |
|---|---|---|
| `shortlink.public-host` | `localhost` | This service's host name, without scheme or port. Links to it or its subdomains are refused. Set it in every real deployment. Blank refuses no own host; an invalid host fails startup. |
| `shortlink.blocked-hosts` | `bit.ly,tinyurl.com,t.co,goo.gl,ow.ly` | Comma-separated shortener domains. Links to them or their subdomains are refused. Setting it replaces the list. An invalid host fails startup. |
| `shortlink.security.bootstrap-keys` | empty | API keys as comma-separated `owner:key` pairs, e.g. `alice:<key1>,bob:<key2>`. A secret: set it from the environment. See below. |
| `shortlink.rate-limit.creations-per-minute` | `60` | Creation requests per owner per minute. Zero or less means 60. |
| `shortlink.cache.redirect-ttl` | `30s` | How long a link stays in an instance's redirect cache after being loaded. Must be positive. A longer value also lengthens how long other instances serve a disabled link. |
| `shortlink.cache.max-size` | `100000` | Maximum cached links per instance. Zero or less means 100000. |
| `shortlink.clicks.queue-capacity` | `10000` | Maximum clicks waiting to be written, per instance. Zero or less means 10000. |
| `shortlink.clicks.batch-size` | `500` | Maximum clicks written to the database in one batch. Zero or less means 500. |
| `shortlink.clicks.flush-interval` | `1s` | How long the writer waits for a click before checking again. Values above 1 s are capped at 1 s; zero or less means 1 s. |
| `shortlink.features.campaigns` | `false` | Turns [campaigns](#campaigns) on: the optional `campaign` on links and the campaign statistics route. Read at startup, so a change needs a restart. Environment variable: `SHORTLINK_FEATURES_CAMPAIGNS`. |

**Turning campaigns on.** Do it only after every instance runs the release with campaigns. According to
`docs/design/DESIGN.md`, the previous release ignores unknown JSON properties and would silently drop a `campaign`.
The design also has the flag change follow `release-calendar.yaml`, like a release.

**Bootstrap keys.** At startup each pair's key hash is inserted or, if present, reassigned to the named owner.
Spaces around entries, owners and keys are trimmed. The first `:` separates owner from key, so a key may contain
`:` but not `,`. A malformed entry fails startup without printing the key. The owner name is what links belong to.
**Known issue (F13):** removing or rotating a key in the property does not revoke the old one. To revoke it, take it
out of the property and delete its row (`key_hash` = SHA-256 hex of the key) from the `api_key` table.

**Known issue (F16, found by inspection):** a changed `creations-per-minute` would not apply to owners that already
have a row in `rate_limit_bucket`.

**Adding libraries.** Add what you need to `pom.xml`. Upgrading Spring Boot is fine when a feature needs a newer
version.

### Framework properties set in `application.yml`

| Property | Value | Meaning |
|---|---|---|
| `spring.application.name` | `shortlink` | Application name. |
| `spring.threads.virtual.enabled` | `true` | Use virtual threads. |
| `spring.datasource.url` | `${DB_URL:jdbc:postgresql://localhost:5432/shortlink}` | Postgres JDBC URL; set with `DB_URL`. |
| `spring.datasource.username` | `${DB_USER:shortlink}` | Database user; set with `DB_USER`. |
| `spring.datasource.password` | `${DB_PASSWORD:shortlink}` | Database password; set with `DB_PASSWORD`. Override the default outside local development. |
| `spring.datasource.hikari.connection-timeout` | `2000` | Milliseconds to wait for a pooled connection. |
| `spring.datasource.hikari.validation-timeout` | `1000` | Milliseconds allowed to validate a connection. |
| `spring.datasource.hikari.maximum-pool-size` | `10` | Maximum pooled connections. |
| `spring.flyway.enabled` | `true` | Run database migrations at startup. |
| `spring.flyway.postgresql.transactional-lock` | `false` | Lets `CREATE INDEX CONCURRENTLY` migrations complete. |
| `spring.mvc.problemdetails.enabled` | `true` | Problem Details for Spring MVC errors. |
| `spring.web.error.path` | `/_internal/error` | [Internal error path](#internal-error-path). Keep it at two or more segments so it cannot clash with a short code. |
| `server.shutdown` | `graceful` | Graceful shutdown. |
| `management.endpoints.web.exposure.include` | `health,info,prometheus,metrics` | Actuator endpoints exposed over HTTP. |
| `management.endpoint.health.probes.enabled` | `true` | Enable liveness and readiness probes. |
| `logging.structured.format.console` | `ecs` | Structured console logs in ECS format. |

## Operations

### Health probes

No API key needed.

```bash
curl -i http://localhost:8080/actuator/health/liveness
curl -i http://localhost:8080/actuator/health/readiness
```

Each answers `200` when healthy and `503` when not:

```json
{"status": "UP"}
```

Both use Spring Boot's default groups, which do **not** include the database, so an instance that loses the database
stays ready and keeps serving cached redirects.

The overall health route is public too. It includes Spring Boot's database check, so expect `503` with status `DOWN`
while the database is unreachable. Do not use it as a liveness or readiness probe.

```bash
curl -i http://localhost:8080/actuator/health
```

### Metrics

> **Metrics are public.** `GET /actuator/metrics`, `GET /actuator/metrics/{name}` and `GET /actuator/prometheus`
> need no API key (ADR 0007). Restrict them at the network or proxy if the application port is reachable by
> untrusted clients.

| Metric | Prometheus name | Meaning |
|---|---|---|
| `shortlink.clicks.dropped` | `shortlink_clicks_dropped_total` | Clicks dropped by this instance: queue full, no daily salt loaded, capture error, or failed batch write. Resets on restart. |

This is the only metric the application defines; the other metrics listed are provided by Spring Boot and its
libraries.

Campaigns add no metric of their own. Requests to the campaign stats route appear in Spring Boot's
`http.server.requests` under the `uri` value `/api/v1/campaigns/{campaign}/stats`.

List metric names:

```bash
curl -i http://localhost:8080/actuator/metrics
```

`200` with a JSON object whose `names` array lists the metrics.

Read one metric:

```bash
curl -i http://localhost:8080/actuator/metrics/shortlink.clicks.dropped
```

`200` (abridged); an unknown metric name answers `404`:

```json
{"name": "shortlink.clicks.dropped", "measurements": [{"statistic": "COUNT", "value": 0.0}]}
```

Prometheus scrape:

```bash
curl -i http://localhost:8080/actuator/prometheus
```

`200` in Prometheus text format, including `shortlink_clicks_dropped_total`.

`info` is listed in `management.endpoints.web.exposure.include` but denied by security:

```bash
curl -i http://localhost:8080/actuator/info
```

`403 forbidden`. Non-`GET` requests to the metrics routes are denied the same way.

**Known issue (F12, found by inspection):** the public redirect rule also matches `GET /actuator`, which would expose
the actuator discovery page.

### When the database is down

| Operation | Behaviour |
|---|---|
| Redirect of a cached code | Answers as before (`302`, or `410` if disabled or expired) until the entry is 30 s old, counted from when it was loaded. Reads do not extend it. |
| Redirect of an uncached code, including unknown codes and aged-out entries | `503 unavailable`. Misses are not cached. A request may first wait for the 2 s connection timeout. |
| Owner API with a key | `503 unavailable`: the key cannot be looked up. |
| Owner API without a key | `401`, as usual. |
| Rate limiter | Fails closed: if its store cannot be reached, creation answers `503`. |
| Clicks | Still queued while today's salt is in memory. Failed batches are discarded, not retried, and counted in `shortlink.clicks.dropped`; so are clicks that find the queue full or no salt. Salts for today and tomorrow are loaded at startup and refreshed every minute. |
| `/api/v1/ping`, liveness, readiness | Unaffected. |
| `/actuator/health` | Expected `503` (`DOWN`). |
| Application startup | Fails: Flyway needs the database. |

Campaigns follow the table above. The campaign statistics route answers `503 unavailable` with a key, also when its
transaction cannot be opened, and `401` without one. Creating and reading tagged links behaves as for other links.

**Known issues, found by inspection:**

- F10: if the database is lost in the middle of a request, just as a transaction opens (storing a new link, or
  reading stats), the answer can be `500 internal-error` instead of `503`.
- F20: each uncached redirect during an outage may log a full stack trace, so public traffic can flood the logs.

### Database migrations

Flyway applies pending migrations at startup. These come after `V5`, which had dropped the index on
`click(code, clicked_at)`:

| Migration | Change |
|---|---|
| `V5_1__restore_click_code_time_idx` | Upstream change by the data team (commit `2f4d77b`). Restores `click_code_time_idx` on `click(code, clicked_at)`, built `CONCURRENTLY` for analytics reads. It may already be applied to shared databases. |
| `V6__link_campaign` | Adds the nullable column `link.campaign` and the check `link_campaign_format` (`NOT VALID`, so existing rows are not scanned). Gives up if it cannot get a lock within 5 s. |
| `V7__link_owner_campaign_idx` | Builds the partial index `link_owner_campaign_idx` on `link(owner, campaign)` `CONCURRENTLY`. |

**Departure from the design.** `docs/design/DESIGN.md` and ADR 0014 (also referred to by ADR 0012) plan a
`V8__click_code_clicked_at_idx` migration that creates `click_code_clicked_at_idx` on `click(code, clicked_at)`.
Upstream `V5_1` already provides that index under the name `click_code_time_idx`, so there is **no `V8`** and no index
called `click_code_clicked_at_idx`. Where those documents name either, read `V5_1` and `click_code_time_idx`. Campaign
statistics rely on this index and `link_owner_campaign_idx`; per-link statistics can use `click_code_time_idx` too.

The restored index is updated on every click insert. Inserts run in the background writer, not on the redirect; if
they fall behind and the queue fills, `shortlink.clicks.dropped` rises. `V5` was added because inserts were slow in
load testing, so watch that counter.

If a concurrent index build (`V5_1` or `V7`) fails partway, it can leave an invalid index that `IF NOT EXISTS` would
skip. Remove it with `DROP INDEX CONCURRENTLY`, run `flyway repair`, then run the migration again.

According to the design, rolling back means redeploying the previous release; the new column, indexes and stored
campaigns stay.

### Disabling links with several instances

Disabling a link evicts it from the cache of the instance that handled the request. Other instances are not
notified, so they may keep redirecting a cached link until its entry expires (up to `shortlink.cache.redirect-ttl`,
30 s by default).
