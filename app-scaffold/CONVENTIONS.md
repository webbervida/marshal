# Conventions

The map for this codebase. Short on purpose: when in doubt, copy the example slice in
`src/main/java/app/shortlink/common/` and its three tests.

## Packages (enforced by ArchUnit in `src/test/java/app/shortlink/arch/`)

| Package | Holds | May depend on |
|---|---|---|
| `api` | Controllers, request/response records, exception handlers | `domain`, `security`, `common` |
| `domain` | Business rules: plain Java, no Spring, no servlet, no SQL | nothing in this app except other `domain` types |
| `persistence` | Repositories (`JdbcClient`), row mapping | `domain` |
| `analytics` | Click capture (async queue, batch writer), stats queries | `domain`, `persistence` |
| `security` | API-key authentication, security filter chain | `domain` |
| `config` | `@Configuration`, beans, properties records | anything |
| `adapter` | The ONLY place allowed to make outbound network calls | `domain` |
| `common` | Cross-cutting web pieces (error handling, example slice) | `domain` |

Domain logic defines ports (interfaces) that `persistence` implements. Controllers never touch repositories.

## Code

- Java 21. Records for data, `final` classes by default, constructor injection only, no field injection.
- Inject `java.time.Clock`; never call `Instant.now()` / `LocalDate.now()` without it.
- No `System.out`/`System.err`; use SLF4J. Never log secrets, API keys, raw IP addresses, or URL query strings.
- Validate at the edge (`api`), enforce invariants in `domain`. Throw domain exceptions; map them in an exception handler.
- Errors are RFC 9457 Problem Details (`ProblemDetail`), `type` = `urn:shortlink:problem:<slug>`.
- Virtual threads are on. Prefer `ReentrantLock` over `synchronized` around blocking I/O.
- Formatting is Spotless (Palantir Java Format); the build formats for you. Error Prone runs on every compile.

## Persistence

- Postgres via Spring `JdbcClient`. SQL lives next to the repository that uses it.
- Flyway migrations in `src/main/resources/db/migration`, named `V<n>__<what>.sql`, never edited after merge.
- Migrations are expand/contract: additive changes only; no `DROP`, no type narrowing, no table rewrite.
  The previous app version must run on the new schema. Indexes on large tables: `CREATE INDEX CONCURRENTLY`
  in a migration of its own with `-- flyway:executeInTransaction=false` on the first line.

## Configuration

- Properties under the `shortlink.` prefix, bound to a `@ConfigurationProperties` record in `config`.
- Every new property has a default in `application.yml` and a line in the README "Configuration" section.
- No environment-specific values in code.

## HTTP

- Base path for the API: `/api/v1`. JSON in and out. `201` + body for creation.
- Authentication: header `X-Api-Key`; unknown or missing key on a protected route answers `401`.
  Accessing another owner's resource answers `403`. Unknown resources answer `404`.
- Public routes are opened explicitly in `security/SecurityConfig`; everything else stays denied.

## Tests

Three styles, all shown in `common/`:

1. **Unit** (`*Test`): no Spring context. Use a fixed `Clock`. Domain logic lives here, most tests too.
2. **Web slice** (`*WebTest`): `@WebMvcTest` + `@Import` of the security config; no database.
3. **Black-box HTTP** (`*HttpTest`): `@SpringBootTest(webEnvironment = RANDOM_PORT)` + RestAssured against the
   real app and the real local Postgres. Routes, statuses and bodies only, never internal classes.

- Tests must be independent: unique aliases and keys per test, no ordering assumptions, no shared mutable state.
- No `@Disabled`, no skipped tests, no `Thread.sleep` loops longer than 5 s.
- `src/test/java/app/shortlink/contract/` is the frozen acceptance contract: read it, never edit it.

## Dependencies

Only what `pom.xml` already declares. The build is offline. A new dependency needs a human approval and a new
sandbox image; finish with status `blocked` and say which dependency and why.
