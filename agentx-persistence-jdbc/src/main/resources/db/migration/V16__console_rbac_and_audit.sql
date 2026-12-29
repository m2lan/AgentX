CREATE TABLE IF NOT EXISTS agentx_console_session (
    session_id        VARCHAR(128) NOT NULL PRIMARY KEY,
    kind              VARCHAR(16)  NOT NULL,
    username          VARCHAR(128) NOT NULL,
    tenant_id         VARCHAR(128) NOT NULL,
    workspace_id      VARCHAR(128) NOT NULL,
    agent_id          VARCHAR(128),
    external_user_id  VARCHAR(128),
    roles             TEXT         NOT NULL,
    csrf_token        VARCHAR(128) NOT NULL,
    created_at        BIGINT       NOT NULL,
    expires_at        BIGINT       NOT NULL,
    CONSTRAINT chk_agentx_console_session_kind
        CHECK (kind IN ('ADMIN', 'APPROVER'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_console_session_expiry
    ON agentx_console_session (kind, expires_at);

CREATE TABLE IF NOT EXISTS agentx_console_admin_audit (
    audit_id     VARCHAR(80)  NOT NULL PRIMARY KEY,
    username     VARCHAR(128) NOT NULL,
    tenant_id    VARCHAR(128) NOT NULL,
    workspace_id VARCHAR(128) NOT NULL,
    roles        TEXT         NOT NULL,
    action       VARCHAR(80)  NOT NULL,
    target_type  VARCHAR(80)  NOT NULL,
    target_id    VARCHAR(160) NOT NULL,
    result       VARCHAR(32)  NOT NULL,
    occurred_at  BIGINT       NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_agentx_console_admin_audit_scope
    ON agentx_console_admin_audit
       (tenant_id, workspace_id, occurred_at, audit_id);
