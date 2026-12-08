-- Marshal event store schema. Idempotent: Schema.migrate applies it on every start.
-- Requires PostgreSQL 14+ (CREATE OR REPLACE TRIGGER).
--
-- Production role model: a migration role OWNS these tables; the application role owns nothing
-- and is granted only SELECT and INSERT on events and blobs, plus SELECT, INSERT, UPDATE on
-- run_heads (the mutable chain tip). Table owners and superusers can disable triggers, so the
-- append-only guarantee below holds against the application role, not against an owner; see
-- dev.marshal.store.TamperTool.

SELECT pg_advisory_xact_lock(hashtext('marshal.schema'));

CREATE TABLE IF NOT EXISTS events (
    run_id            text        NOT NULL CHECK (run_id <> ''),
    seq               bigint      NOT NULL CHECK (seq >= 1),
    at                timestamptz NOT NULL,
    node_id           text,
    attempt           integer     NOT NULL CHECK (attempt >= 0),
    actor             text        NOT NULL,
    type              text        NOT NULL,
    payload           jsonb       NOT NULL,  -- query projection only; never hashed
    payload_canonical text        NOT NULL,  -- exact text that payload_hash commits to
    payload_hash      text        NOT NULL CHECK (payload_hash ~ '^[0-9a-f]{64}$'),
    model_id          text,
    prompt_hash       text        CHECK (prompt_hash ~ '^[0-9a-f]{64}$'),
    provenance        text        NOT NULL CHECK (provenance IN ('live', 'replay')),
    prev_hash         text        NOT NULL CHECK (prev_hash ~ '^[0-9a-f]{64}$'),
    hash              text        NOT NULL CHECK (hash ~ '^[0-9a-f]{64}$'),
    PRIMARY KEY (run_id, seq)
);

CREATE TABLE IF NOT EXISTS blobs (
    sha256 text  PRIMARY KEY CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    bytes  bytea NOT NULL
);

-- One row per run: the chain tip. Appends lock this row (SELECT ... FOR UPDATE) to serialise.
CREATE TABLE IF NOT EXISTS run_heads (
    run_id text   PRIMARY KEY,
    seq    bigint NOT NULL CHECK (seq >= 0),
    hash   text   NOT NULL CHECK (hash ~ '^[0-9a-f]{64}$')
);

CREATE OR REPLACE FUNCTION marshal_reject_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'marshal: % on % is forbidden; the table is append-only', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE OR REPLACE TRIGGER events_append_only
    BEFORE UPDATE OR DELETE ON events FOR EACH ROW EXECUTE FUNCTION marshal_reject_mutation();
CREATE OR REPLACE TRIGGER events_no_truncate
    BEFORE TRUNCATE ON events FOR EACH STATEMENT EXECUTE FUNCTION marshal_reject_mutation();
CREATE OR REPLACE TRIGGER blobs_append_only
    BEFORE UPDATE OR DELETE ON blobs FOR EACH ROW EXECUTE FUNCTION marshal_reject_mutation();
CREATE OR REPLACE TRIGGER blobs_no_truncate
    BEFORE TRUNCATE ON blobs FOR EACH STATEMENT EXECUTE FUNCTION marshal_reject_mutation();

REVOKE UPDATE, DELETE, TRUNCATE ON events, blobs FROM PUBLIC;
