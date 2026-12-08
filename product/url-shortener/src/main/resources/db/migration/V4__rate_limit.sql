-- Per-owner creation rate limit shared by all instances (ADR 0002, REQ-038/039). Bucket4j's PostgreSQL schema
-- with a String key (the owner). The table is new and tiny (one row per owner).
CREATE TABLE rate_limit_bucket (
    id         TEXT COLLATE "C" PRIMARY KEY,
    state      BYTEA,
    expires_at BIGINT
);
