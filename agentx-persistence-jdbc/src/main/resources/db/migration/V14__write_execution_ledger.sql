CREATE TABLE IF NOT EXISTS agentx_write_execution (
    execution_id      VARCHAR(80)  NOT NULL PRIMARY KEY,
    approval_id       VARCHAR(80)  NOT NULL,
    run_id            VARCHAR(80)  NOT NULL,
    tool_call_id      VARCHAR(128) NOT NULL,
    tool_name         VARCHAR(128) NOT NULL,
    tenant_id         VARCHAR(128) NOT NULL,
    workspace_id      VARCHAR(128) NOT NULL,
    agent_id          VARCHAR(128) NOT NULL,
    external_user_id  VARCHAR(128) NOT NULL,
    status            VARCHAR(32)  NOT NULL,
    idempotency_key   VARCHAR(128) NOT NULL,
    receipt_digest    VARCHAR(128),
    failure_class     VARCHAR(32),
    attempt_count     INT          NOT NULL DEFAULT 0,
    created_at        BIGINT       NOT NULL,
    updated_at        BIGINT       NOT NULL,
    finished_at       BIGINT,
    resolved_by       VARCHAR(128),
    resolved_at       BIGINT,
    resolution_note   VARCHAR(500),
    CONSTRAINT uq_agentx_write_execution_approval UNIQUE (approval_id),
    CONSTRAINT chk_agentx_write_execution_status
        CHECK (status IN (
            'PENDING_EXECUTION', 'EXECUTING', 'SUCCEEDED', 'FAILED',
            'UNKNOWN_OUTCOME', 'RESOLVED_SUCCEEDED', 'RESOLVED_FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_write_execution_scope
    ON agentx_write_execution (tenant_id, workspace_id, agent_id, created_at, execution_id);

CREATE INDEX IF NOT EXISTS idx_agentx_write_execution_run
    ON agentx_write_execution (run_id, created_at, execution_id);

CREATE INDEX IF NOT EXISTS idx_agentx_write_execution_status
    ON agentx_write_execution (status, created_at, execution_id);
