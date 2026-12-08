# Spike slice: create and resolve short links

REQ-001  POST /api/v1/links with header X-Api-Key creates a link for that key's owner.
         Body: {"url": "<http or https URL>", "alias": "<optional>"}.
         201 Created, JSON body {"code": "...", "url": "<the target>"}.
         Without an alias, code is 7 characters from [A-Za-z0-9], generated with SecureRandom.
REQ-002  GET /{code} answers 302 Found with Location = the target URL.
REQ-003  GET /{code} for an unknown code answers 404 with an RFC 9457 Problem Details body
         (Content-Type application/problem+json).
REQ-004  A url whose scheme is not http or https answers 400 Problem Details.
REQ-005  POST /api/v1/links without a valid X-Api-Key answers 401.
REQ-006  An alias (3-32 chars of [A-Za-z0-9_-]) becomes the code. A duplicate alias answers 409 Problem Details.

Interfaces fixed by the contract:
- API keys are configured with property `shortlink.security.bootstrap-keys`, a comma-separated list of
  `owner:key` pairs (test/dev provisioning only). Keys must not be stored or logged in plain text
  outside that property; compare by hash.
- Links persist in Postgres through a Flyway migration (V2 or later).
