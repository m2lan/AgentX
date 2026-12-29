CREATE TABLE IF NOT EXISTS agentx_approval_checkpoint (
    checkpoint_id           VARCHAR(80)  NOT NULL PRIMARY KEY,
    approval_id             VARCHAR(80)  NOT NULL,
    run_id                  VARCHAR(80)  NOT NULL,
    agent_version           BIGINT,
    tool_call_id            VARCHAR(128) NOT NULL,
    tool_name               VARCHAR(128) NOT NULL,
    status                  VARCHAR(24)  NOT NULL,
    confirmed_result_digest VARCHAR(128),
    attempts                INT          NOT NULL DEFAULT 0,
    claimed_by              VARCHAR(128),
    created_at              BIGINT       NOT NULL,
    updated_at              BIGINT       NOT NULL,
    completed_at            BIGINT,
    CONSTRAINT uq_agentx_approval_checkpoint_approval UNIQUE (approval_id),
    CONSTRAINT chk_agentx_approval_checkpoint_status
        CHECK (status IN (
            'WAITING_APPROVAL', 'CLAIMED', 'COMPLETED', 'CANCELLED'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_approval_checkpoint_run
    ON agentx_approval_checkpoint (run_id, status);

CREATE INDEX IF NOT EXISTS idx_agentx_approval_checkpoint_status
    ON agentx_approval_checkpoint (status, created_at, checkpoint_id);
