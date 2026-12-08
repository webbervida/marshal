-- Restores the index V5 dropped: per-link analytics read click by (code, clicked_at), and without it
-- those reads scan the table. Built CONCURRENTLY so click inserts are not blocked (no table-locking DDL).
CREATE INDEX CONCURRENTLY IF NOT EXISTS click_code_time_idx ON click (code, clicked_at);
