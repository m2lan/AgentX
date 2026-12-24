CREATE TABLE IF NOT EXISTS agentx_tool_approval (
    approval_id   VARCHAR(80)  NOT NULL PRIMARY KEY,
    run_id        VARCHAR(80)  NOT NULL,
    tool_call_id  VARCHAR(128) NOT NULL,
    tool_name     VARCHAR(128) NOT NULL,
    arguments_json TEXT        NOT NULL,
    status        VARCHAR(32)  NOT NULL,
    created_at    BIGINT       NOT NULL,
    decided_at    BIGINT,
    decided_by    VARCHAR(128),
    completed_at  BIGINT,
    error         TEXT,
    CONSTRAINT fk_agentx_tool_approval_run
        FOREIGN KEY (run_id) REFERENCES agentx_run (run_id) ON DELETE CASCADE,
    CONSTRAINT chk_agentx_tool_approval_status
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'EXPIRED', 'EXECUTED', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_tool_approval_run
    ON agentx_tool_approval (run_id, created_at);

CREATE INDEX IF NOT EXISTS idx_agentx_tool_approval_pending
    ON agentx_tool_approval (run_id, status);
