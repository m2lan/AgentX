CREATE TABLE IF NOT EXISTS agentx_cost_window (
    tenant_id        VARCHAR(128) NOT NULL,
    workspace_id     VARCHAR(128) NOT NULL,
    agent_id         VARCHAR(128) NOT NULL,
    external_user_id VARCHAR(128) NOT NULL,
    currency         VARCHAR(3)   NOT NULL,
    window_start     BIGINT       NOT NULL,
    used_cost        DECIMAL(38, 12) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, agent_id, external_user_id, currency, window_start),
    CONSTRAINT chk_agentx_cost_window_used CHECK (used_cost >= 0)
);
