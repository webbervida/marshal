-- Links, API keys and idempotency keys (DESIGN "Data model"). All tables are new, so plain CREATE INDEX is fine.

-- API keys are stored only as hex SHA-256 hashes, never in plaintext (REQ-041, ADR 0006).
CREATE TABLE api_key (
    key_hash   CHAR(64)    PRIMARY KEY,
    owner      TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- One case-sensitive code namespace shared by aliases and generated codes (ADR 0005).
CREATE TABLE link (
    code       TEXT COLLATE "C" PRIMARY KEY,
    owner      TEXT        NOT NULL,
    target_url TEXT        NOT NULL CHECK (length(target_url) <= 2048),
    expires_at TIMESTAMPTZ NULL,
    disabled   BOOLEAN     NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX link_owner_idx ON link (owner, created_at);

-- Created now so the idempotency feature needs no schema change later.
CREATE TABLE idempotency_key (
    owner        TEXT        NOT NULL,
    idem_key     TEXT        NOT NULL,
    request_hash CHAR(64)    NOT NULL,
    link_code    TEXT COLLATE "C" NOT NULL REFERENCES link (code),
    created_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (owner, idem_key)
);
