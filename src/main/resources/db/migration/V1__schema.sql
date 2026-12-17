-- Plans: the exact plan file bytes, addressed by SHA-256. Immutable once written.
CREATE TABLE plans (
    plan_hash   CHAR(64)    PRIMARY KEY,
    plan_bytes  BYTEA       NOT NULL,
    summary     JSONB       NOT NULL,
    created_by  TEXT        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL
);

-- Approvals: the durable state machine. Status changes are compare-and-set UPDATEs.
CREATE TABLE approvals (
    id               UUID        PRIMARY KEY,
    tool             TEXT        NOT NULL,
    plan_hash        CHAR(64)    REFERENCES plans (plan_hash),
    instance_id      TEXT,
    requested_by     TEXT        NOT NULL,
    status           TEXT        NOT NULL CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'EXECUTING', 'SUCCEEDED',
                                                            'FAILED', 'INTERRUPTED', 'REJECTED', 'EXPIRED', 'DENIED')),
    risk             DOUBLE PRECISION,
    p_costs_money    DOUBLE PRECISION,
    p_destroys_data  DOUBLE PRECISION,
    confidence       DOUBLE PRECISION,
    model_failure    TEXT,
    reason           TEXT,
    decided_by       TEXT,
    created_at       TIMESTAMPTZ NOT NULL,
    decided_at       TIMESTAMPTZ,
    expires_at       TIMESTAMPTZ NOT NULL,
    outcome          TEXT,
    CONSTRAINT approvals_one_target CHECK ((plan_hash IS NULL) <> (instance_id IS NULL))
);
CREATE INDEX approvals_status_idx ON approvals (status, decided_at);

-- Executions: at most one per approval, and at most one per idempotency key.
CREATE TABLE executions (
    id               UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    approval_id      UUID        NOT NULL UNIQUE REFERENCES approvals (id),
    idempotency_key  TEXT        NOT NULL UNIQUE,
    status           TEXT        NOT NULL,
    started_at       TIMESTAMPTZ NOT NULL,
    lease_until      TIMESTAMPTZ NOT NULL,
    finished_at      TIMESTAMPTZ,
    output_excerpt   TEXT
);

-- Kill switches. No row means enabled.
CREATE TABLE tool_switches (
    tool        TEXT        PRIMARY KEY,
    enabled     BOOLEAN     NOT NULL,
    changed_by  TEXT        NOT NULL,
    changed_at  TIMESTAMPTZ NOT NULL
);

-- Audit: append-only and hash-chained. row_hash = sha256(prev_hash || canonical row).
CREATE TABLE audit_log (
    id               BIGSERIAL   PRIMARY KEY,
    ts               TIMESTAMPTZ NOT NULL,
    actor            TEXT        NOT NULL,
    actor_type       TEXT        NOT NULL,
    tool             TEXT        NOT NULL,
    args_hash        CHAR(64)    NOT NULL,
    decision         TEXT        NOT NULL,
    rule_id          TEXT,
    risk             DOUBLE PRECISION,
    p_costs_money    DOUBLE PRECISION,
    p_destroys_data  DOUBLE PRECISION,
    confidence       DOUBLE PRECISION,
    outcome          TEXT,
    approval_id      UUID,
    prev_hash        CHAR(64)    NOT NULL,
    row_hash         CHAR(64)    NOT NULL UNIQUE
);

CREATE FUNCTION audit_log_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only (% blocked)', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_log_no_update_delete BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();
CREATE TRIGGER audit_log_no_truncate BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_append_only();

-- Least privilege for the runtime role, when it exists (docker-compose creates it; tests run as owner).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'gatekeeper_app') THEN
        GRANT SELECT, INSERT ON plans TO gatekeeper_app;
        GRANT SELECT, INSERT, UPDATE ON approvals, executions, tool_switches TO gatekeeper_app;
        GRANT SELECT, INSERT ON audit_log TO gatekeeper_app;
        GRANT USAGE ON SEQUENCE audit_log_id_seq TO gatekeeper_app;
    END IF;
END
$$;
