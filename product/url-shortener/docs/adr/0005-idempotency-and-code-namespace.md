# 0005 Idempotency-Key storage and a single global code namespace

## Context
REQ-004..006: same owner + same Idempotency-Key + same body -> 200 with the same link; a different body -> 409;
keys are scoped per owner. REQ-016: a duplicate alias -> 409 for any owner. Aliases and generated codes are both
served at `/{code}`.

## Decision
- Table `idempotency_key(owner, idem_key, request_hash, link_code)` with PK `(owner, idem_key)`.
  `request_hash` = SHA-256 of the normalized command (normalized url | alias | expiresAt instant), so harmless
  differences such as host case or IDN vs punycode count as the same body.
- Order: validate (400) -> look up the key (200 replay / 409) -> insert the link and key row in one transaction.
  If a concurrent request inserted the same key first (PK violation), roll back and repeat the lookup.
- Keys have no TTL for now; a key is at most 255 chars (else 400).
- `link.code` is one case-sensitive PK shared by aliases and generated codes. Generated codes use
  `INSERT ... ON CONFLICT DO NOTHING` and up to 5 retries.

## Consequences
- Because validation runs first, replaying a request whose expiresAt has since passed answers 400, not 200.
- The idempotency table grows without bound; a retention job is a follow-up.
- An owner can never take an alias that another owner already holds, even one that is disabled.
