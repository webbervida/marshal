# 0004 Visitor hash with a random daily salt shared through Postgres

## Context
REQ-030/031: visitor hash = SHA-256(ip + daily salt); raw IPs are never stored or logged. Unique-visitor counts
must be consistent across instances, so every instance needs the same salt for a given UTC day.

## Decision
- Table `visitor_salt(day DATE PK, salt CHAR(64))`, holding 32 random bytes in hex from SecureRandom. The first
  instance to need a day inserts it (`ON CONFLICT DO NOTHING`), and everyone then reads it.
- `analytics/PostgresDailySaltSource` loads today's and tomorrow's salt at startup and on a schedule, and serves
  them from memory. The redirect thread never queries the DB.
- `domain/VisitorHasher`: hex SHA-256 of UTF-8(ip + saltHex). It runs in the request thread, so the queue and the
  DB only ever see the hash.
- If the salt for today is not loaded (DB down since startup), the click is dropped and counted.
- Client IP = `getRemoteAddr()`. `X-Forwarded-For` is not trusted.

## Consequences
- Old salts stay in the table, so a past day's hashes can still be brute-forced over the IPv4 space by someone with
  DB access. A purge of salts older than 1 day is proposed as a follow-up ticket.
- Behind a reverse proxy every visitor looks the same until forwarded headers are configured.
