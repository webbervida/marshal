-- URL-303 campaigns (expand only, DESIGN "Data model", ADR 0012). Metadata-only changes: a nullable column without
-- default and a CHECK added NOT VALID, so no table rewrite and no scan. NULL passes the CHECK, so the previous release
-- (which never names the column) keeps working. Fail fast instead of queueing behind long-running transactions;
-- SET LOCAL keeps the timeout inside this migration's transaction (it must not leak into the pooled connection).
SET LOCAL lock_timeout = '5s';

ALTER TABLE link ADD COLUMN campaign TEXT COLLATE "C" NULL;

ALTER TABLE link
    ADD CONSTRAINT link_campaign_format CHECK (campaign ~ '^[A-Za-z0-9_-]{1,64}$') NOT VALID;
