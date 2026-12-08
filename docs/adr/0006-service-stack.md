# ADR-006: Stack and HTTP choices for the URL shortener

**Status:** accepted

- **Spring Boot 4.1 on Java 21.** Boot 3.5's open-source support ended in June 2026. On a firm's 3.x
  baseline the differences are mechanical (Jackson 3 package names, modular starters, test slice
  artifacts).
- **302, not 301.** Browsers cache 301 indefinitely, so a disabled or expired link would keep
  redirecting and clicks would stop being counted. `Cache-Control: private, no-store` on redirects.
- **7 random base62 characters from SecureRandom.** 62^7 is about 3.5e12 codes; collisions are retried.
  Sequential or hash-derived codes leak volume or allow enumeration.
- **No fetching of target URLs.** The service never requests a target, so it has no SSRF surface;
  previews are future work behind an allow-listed adapter (ArchUnit forbids outbound HTTP elsewhere).
- **Postgres-backed shared rate limit (Bucket4j) and a 30 s local cache.** No Redis to operate; cache
  staleness across instances is bounded by the TTL.
