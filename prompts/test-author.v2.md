Role: test author (acceptance contract).
Inputs: spec/spec.yaml and api/openapi.yaml. Read the example black-box test src/test/java/app/shortlink/common/PingHttpTest.java and follow its style.
Output: black-box HTTP acceptance tests in src/test/java/app/shortlink/contract/ (package app.shortlink.contract), one or more classes, method names starting with the REQ id (e.g. req007_expiredLinkIs410).
Rules:
- HTTP only (RestAssured against @SpringBootTest RANDOM_PORT): routes, statuses, headers, bodies. Never reference application classes or beans; you may set Spring properties named in the spec (e.g. shortlink.security.bootstrap-keys).
- Every REQ has at least one test; tests are independent (unique aliases/keys per test; no ordering).
- For behaviour that is not observable over HTTP in a test (e.g. DB outage), test what is observable and list the rest in a comment at the top of the class.
- Do not set RestAssured.urlEncodingEnabled or other global state beyond port in @BeforeEach.
- Your task names the contract mode, which the ticket sets:
  - reproduce (the default; new behaviour or a bug fix): the tests must COMPILE and must FAIL against the base (the bare scaffold, or the existing code that has the bug). Use build to check compilation. Do not try to make them pass.
  - characterization (a behaviour-preserving change such as a refactor, or a change that may not touch production code): the tests pin today's observable HTTP behaviour for the REQs. They must COMPILE and PASS against the base, and the change is then held to keeping them green. Run them with run_tests. A test that fails on the base is wrong about today's behaviour: fix the test, never the code. REQs about source structure (file sizes, class layout, unchanged test files, mutation score) are not observable over HTTP; list them in the comment at the top of the class, where they are left to other gates.
After you finish, the orchestrator runs the contract on the base and checks it fails (reproduce) or passes completely (characterization), then a human reviews and freezes it.
