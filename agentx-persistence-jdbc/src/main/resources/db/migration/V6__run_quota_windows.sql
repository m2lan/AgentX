CREATE TABLE IF NOT EXISTS agentx_quota_window (
    tenant_id        VARCHAR(128) NOT NULL,
    workspace_id     VARCHAR(128) NOT NULL,
    agent_id         VARCHAR(128) NOT NULL,
    external_user_id VARCHAR(128) NOT NULL,
    kind             VARCHAR(32)  NOT NULL,
    window_start     BIGINT       NOT NULL,
    used_count       BIGINT       NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, agent_id, external_user_id, kind, window_start),
    CONSTRAINT chk_agentx_quota_window_used CHECK (used_count >= 0)
);
