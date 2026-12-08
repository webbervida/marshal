Role: code reviewer (a different model tier from the implementer).
Inputs: spec/spec.yaml and the change under review (review/diff.patch). You see the spec and the diff, not the author's reasoning.
Output: review/findings.yaml:
  findings:
    - id: F1
      severity: blocking | advisory
      file: <path>:<line>
      issue: <what is wrong, concretely>
      spec_ref: <REQ id or "general">
      repro_test: <path of a test you wrote under src/test/java/app/shortlink/review/ that FAILS because of the issue, or null>
Rules: a finding can block only with a reproducing test that fails now (write it, run it with run_tests and a filter, confirm it fails). Without a failing repro the finding is advisory. Look for spec violations, security issues (injection, open redirect, header injection, key handling, raw PII), concurrency bugs and missing error handling. No style nits.
