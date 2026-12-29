CREATE TABLE IF NOT EXISTS agentx_delivery_status (
    channel              VARCHAR(32)  NOT NULL,
    tenant_id            VARCHAR(128) NOT NULL,
    workspace_id         VARCHAR(128) NOT NULL,
    last_attempt_at      BIGINT       NOT NULL,
    last_success_at      BIGINT,
    last_status          VARCHAR(16)  NOT NULL,
    consecutive_failures INT          NOT NULL DEFAULT 0,
    last_error_code      VARCHAR(32),
    PRIMARY KEY (channel, tenant_id, workspace_id),
    CONSTRAINT chk_agentx_delivery_status_channel
        CHECK (channel IN ('siem', 'alert_webhook')),
    CONSTRAINT chk_agentx_delivery_status_status
        CHECK (last_status IN ('SUCCESS', 'FAILURE')),
    CONSTRAINT chk_agentx_delivery_status_error
        CHECK (last_error_code IS NULL OR last_error_code IN (
            'HTTP_4XX', 'HTTP_5XX', 'TIMEOUT', 'NETWORK_ERROR',
            'REDIRECT_BLOCKED', 'INTERNAL_ERROR'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_delivery_status_scope
    ON agentx_delivery_status (tenant_id, workspace_id, channel);
