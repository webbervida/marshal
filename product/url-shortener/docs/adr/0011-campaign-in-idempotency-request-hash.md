# 0011: Campaign is part of the Idempotency-Key request hash (supersedes the request_hash bullet of 0005)

## Context
ADR 0005 defines `request_hash = SHA-256(normalizedUrl | alias | expiresAt)`. URL-303 adds an optional `campaign`
to the create body. Same key + a different campaign must be a different body (409), and a replay must return the
same campaign (REQ-003). Hashes already stored in `idempotency_key` must keep matching after deploy, and existing
tests pin `requestHash(url, alias, expiresAt)` and `sha256("https://e.com||")`.

## Decision
- `requestHash(url, alias, expiresAt, campaign)`: when `campaign` is null the input is exactly the 0005 string;
  otherwise `"|" + campaign` is appended. The 3-arg `requestHash` stays and delegates with `campaign = null`.
- Campaign is validated with the other fields before the key lookup (0005 order: validate -> lookup -> insert).
- Everything else in ADR 0005 stands (key scope, 255-char limit, global case-sensitive code namespace).

## Consequences
- Rows stored before URL-303 replay unchanged; no data migration of `idempotency_key`.
- A request with the flag off and a campaign is rejected (400) before the lookup, so it can neither replay nor
  conflict. Replaying a tagged create without its campaign answers 409 (different body).
- Campaign values cannot contain `|`, so the appended part cannot collide with a 3-part input of the same fields.
