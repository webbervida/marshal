-- Baseline. Migrations are expand/contract only (see CONVENTIONS.md):
-- additive changes, CREATE INDEX CONCURRENTLY, no table-locking DDL, schema must stay
-- compatible with the previous app version.
CREATE TABLE app_info (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
INSERT INTO app_info (key, value) VALUES ('schema_baseline', '1');
