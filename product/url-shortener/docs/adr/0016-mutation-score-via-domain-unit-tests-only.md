# 0016: Raise the domain mutation score with unit tests only; equivalent mutants go to a ledger

## Context
URL-304 requires the PIT mutation score (killed / all generated mutants) of `app.shortlink.domain.*` to rise by
>= 2 percentage points over a baseline run on the unchanged code, with the existing pom.xml PIT configuration
(default mutators, `targetTests app.shortlink.*`). `src/main` must stay byte-identical, so mutants cannot be
removed by refactoring, and `pom.xml` (mutators, excludes, threshold) must not be tuned to inflate the score.
Some survivors are provably equivalent, e.g. `RateLimitedException.secondsToWait` CONDITIONALS_BOUNDARY on
`nanos <= 0` -> `< 0`: for `nanos == 0` both paths return 1.

## Decision
- Order: baseline PIT run first (on the untouched tree, same command), keep its `mutations.xml`; then add tests.
- New tests are plain JUnit 5 + AssertJ unit tests in `src/test/java/app/shortlink/domain/` (no Spring, no DB,
  fixed `Clock`), aimed at mutants the baseline reports SURVIVED or NO_COVERAGE. NO_COVERAGE counts too (Q1).
- Prefer extending the existing `<Class>Test`; add `<Class>Test` for classes without one.
- Every test asserts observable behaviour (return value, exception type and message), never just "no exception",
  so it kills the mutant for the right reason and survives refactoring.
- `src/test/resources/equivalent-mutants.md` lists each post-change survivor judged unkillable as
  `Class | method | line | mutator | one-line reason`; if none, it says "No equivalent mutants were identified."
  Only mutants that are SURVIVED in the post-change report may be listed.
- No change to `pom.xml`, `src/main/**`, `api/openapi.yaml` or `src/test/java/app/shortlink/contract/**`.

## Consequences
- The rise is real test strength on business rules, measured with the same setup as the baseline.
- PIT still runs `*HttpTest` (needs local Postgres) because `targetTests` is `app.shortlink.*`; the baseline and
  after runs must both have it, or the scores are not comparable.
- Equivalent mutants stay in the score's denominator; the ledger explains them instead of hiding them.
