-- Clicks and the shared daily visitor salt (DESIGN "Data model", ADR 0003, ADR 0004). All tables are new, so plain
-- CREATE INDEX is fine.

-- One row per recorded click. Privacy (REQ-031): there is no column for the client IP or for any query string;
-- the referrer is reduced to its host before it is queued, and the visitor is only a salted SHA-256 hash.
-- No FK to link: batch inserts stay cheap, and links are never deleted.
CREATE TABLE click (
    id            BIGSERIAL   PRIMARY KEY,
    code          TEXT COLLATE "C" NOT NULL,
    clicked_at    TIMESTAMPTZ NOT NULL,
    referrer_host TEXT        NULL CHECK (referrer_host NOT LIKE '%?%' AND referrer_host NOT LIKE '%/%'),
    ua_class      TEXT        NOT NULL CHECK (ua_class IN ('browser', 'bot', 'other')),
    visitor_hash  CHAR(64)    NOT NULL
);

CREATE INDEX click_code_time_idx ON click (code, clicked_at);

-- 32 random bytes in hex per UTC day, shared by all instances (first writer wins).
CREATE TABLE visitor_salt (
    day  DATE     PRIMARY KEY,
    salt CHAR(64) NOT NULL
);
