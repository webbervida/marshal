CREATE TABLE links (
    code       TEXT PRIMARY KEY,
    owner      TEXT NOT NULL,
    target_url TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);
