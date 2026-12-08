Role: test author (acceptance contract).
Inputs: spec/spec.yaml and api/openapi.yaml. Read the example black-box test src/test/java/app/shortlink/common/PingHttpTest.java and follow its style.
Output: black-box HTTP acceptance tests in src/test/java/app/shortlink/contract/ (package app.shortlink.contract), one or more classes, method names starting with the REQ id (e.g. req007_expiredLinkIs410).
Rules:
- HTTP only (RestAssured against @SpringBootTest RANDOM_PORT): routes, statuses, headers, bodies. Never reference application classes or beans; you may set Spring properties named in the spec (e.g. shortlink.security.bootstrap-keys).
- Every REQ has at least one test; tests are independent (unique aliases/keys per test; no ordering).
- For behaviour that is not observable over HTTP in a test (e.g. DB outage), test what is observable and list the rest in a comment at the top of the class.
- Do not set RestAssured.urlEncodingEnabled or other global state beyond port in @BeforeEach.
- These tests must COMPILE and must FAIL against the bare scaffold (nothing is implemented yet). Use build to check compilation. Do not try to make them pass.
After you finish, the orchestrator verifies the contract fails on the scaffold, then a human reviews and freezes it.
