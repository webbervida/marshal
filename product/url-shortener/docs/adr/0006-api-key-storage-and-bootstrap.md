# 0006 API keys as unsalted SHA-256, owners as plain text, bootstrap from properties

## Context
REQ-041/042: keys are stored only as SHA-256 hashes; bootstrap keys come from
`shortlink.security.bootstrap-keys=owner:key,...`. There is no owner-management API in scope.

## Decision
- `api_key(key_hash CHAR(64) PK, owner TEXT)`. Lookup is by hash equality, so the hash must be deterministic:
  plain SHA-256 with no per-key salt, and no slow KDF.
- Owners are identified by the text name from the bootstrap pair. There is no `owner` table; `link.owner` and
  `idempotency_key.owner` hold that name.
- `config/ApiKeyBootstrap` (ApplicationRunner) parses the property and upserts each pair
  (`ON CONFLICT (key_hash) DO UPDATE SET owner`). A malformed entry fails startup with a message that names the
  owner but never the key.
- `security/ApiKeyAuthenticationFilter` sets an `Authentication` whose principal is `OwnerId`. A missing or
  unknown key gets 401 Problem Details from `ProblemAuthenticationEntryPoint`; a DB error gets 503.

## Consequences
- Unsalted SHA-256 is only acceptable for high-entropy, machine-generated keys. Short human keys like `k1` (tests)
  could be brute-forced from a DB dump.
- Plaintext keys sit in configuration; production should take them from a secret store.
- Removing a key from the property does not revoke it (upsert only).
