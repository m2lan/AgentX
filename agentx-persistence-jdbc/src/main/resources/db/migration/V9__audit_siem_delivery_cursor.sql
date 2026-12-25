CREATE TABLE IF NOT EXISTS agentx_audit_siem_cursor (
    id           VARCHAR(64)  PRIMARY KEY,
    cursor_token VARCHAR(512),
    updated_at   BIGINT       NOT NULL,
    locked_by    VARCHAR(128),
    locked_until BIGINT
);
