CREATE TABLE IF NOT EXISTS agentx_console_login_rate_limit (
    bucket_key      VARCHAR(128) NOT NULL,
    window_start_ms BIGINT       NOT NULL,
    failure_count   INT          NOT NULL,
    expires_at      BIGINT       NOT NULL,
    PRIMARY KEY (bucket_key, window_start_ms)
);

CREATE INDEX IF NOT EXISTS idx_agentx_console_login_rate_limit_expiry
    ON agentx_console_login_rate_limit (expires_at);
