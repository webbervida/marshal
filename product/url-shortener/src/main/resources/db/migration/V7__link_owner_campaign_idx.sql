-- flyway:executeInTransaction=false
-- URL-303: campaign stats look up an owner's links in one campaign. Built CONCURRENTLY so writes to link continue.
-- If this fails, drop the INVALID index with DROP INDEX CONCURRENTLY, run flyway repair and re-run.
CREATE INDEX CONCURRENTLY IF NOT EXISTS link_owner_campaign_idx ON link (owner, campaign) WHERE campaign IS NOT NULL;
