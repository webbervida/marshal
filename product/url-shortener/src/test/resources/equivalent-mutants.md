# Equivalent mutants

- Ticket: URL-304
- Tool: PIT 1.30.2, default mutators (existing pom.xml configuration, unchanged)
- targetClasses: `app.shortlink.domain.*`

Mutants that survive the post-change run and that no test can kill, because the mutated code cannot change any
observable result. Each one is executed by the domain unit tests, so PIT reports it SURVIVED (not NO_COVERAGE).

Format: `Class | method | line | mutator | one-line reason`

RateLimitedException | secondsToWait | 22 | ConditionalsBoundaryMutator (<= -> <) | nanos == 0: the early return gives 1 and the fall-through gives Math.max(1, 0) = 1
ReferrerHost | schemeAndAuthority | 65 | ConditionalsBoundaryMutator (<= -> <) | sep == 0 means the value starts with "://", and java.net.URI always rejects a head with an empty scheme, so of() returns null on both paths
ReferrerHost | hostFromAuthority | 90 | ConditionalsBoundaryMutator (< -> <=) | colon == 0: the original returns null for the empty host, the mutant returns ":port", which matches neither HOST nor IPV6, so of() returns null on both paths
UrlPolicy | normalizeAuthority | 107 | ConditionalsBoundaryMutator (< -> <=) | the authority starts with '[', so indexOf(']') is never 0 and close <= 0 equals close < 0
UrlPolicy | normalizeAuthority | 122 | ConditionalsBoundaryMutator (< -> <=) | colon == 0 makes rawHost empty, so toAsciiHost throws "url must have a host" on the next line before port is ever read
UrlPolicy | canonicalHost | 165 | ConditionalsBoundaryMutator (> -> >=) | callers pass only hosts that matched HOST (first character is never '.'), so the loop stops at end >= 1 and end == 0 is unreachable
