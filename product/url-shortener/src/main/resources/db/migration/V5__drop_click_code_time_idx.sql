-- Click inserts were slow in load testing; this index is not used by the redirect path. Drop it.
DROP INDEX IF EXISTS click_code_time_idx;
