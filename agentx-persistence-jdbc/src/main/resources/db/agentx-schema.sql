CREATE TABLE IF NOT EXISTS agentx_session (
    session_id       VARCHAR(80)  PRIMARY KEY,
    tenant_id        VARCHAR(128) NOT NULL,
    workspace_id     VARCHAR(128) NOT NULL,
    external_user_id VARCHAR(128) NOT NULL,
    agent_id         VARCHAR(128) NOT NULL,
    title            VARCHAR(200) NOT NULL,
    context_json     TEXT         NOT NULL,
    created_at       BIGINT NOT NULL,
    updated_at       BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_agentx_session_owner
    ON agentx_session (tenant_id, workspace_id, agent_id, external_user_id);

CREATE TABLE IF NOT EXISTS agentx_run (
    run_id           VARCHAR(80)  PRIMARY KEY,
    session_id       VARCHAR(80)  NOT NULL,
    tenant_id        VARCHAR(128) NOT NULL,
    workspace_id     VARCHAR(128) NOT NULL,
    external_user_id VARCHAR(128) NOT NULL,
    agent_id         VARCHAR(128) NOT NULL,
    input_text       TEXT         NOT NULL,
    status           VARCHAR(32)  NOT NULL,
    lease_owner      VARCHAR(128),
    lease_expires_at BIGINT,
    attempts         INT          NOT NULL DEFAULT 0,
    reply            TEXT,
    error            TEXT,
    version          BIGINT NOT NULL DEFAULT 0,
    created_at       BIGINT NOT NULL,
    completed_at     BIGINT,
    CONSTRAINT fk_agentx_run_session
        FOREIGN KEY (session_id) REFERENCES agentx_session (session_id),
    CONSTRAINT chk_agentx_run_status
        CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_run_session
    ON agentx_run (session_id, created_at);

CREATE INDEX IF NOT EXISTS idx_agentx_run_owner
    ON agentx_run (tenant_id, workspace_id, agent_id, external_user_id);

CREATE INDEX IF NOT EXISTS idx_agentx_run_lease
    ON agentx_run (status, lease_expires_at);

CREATE TABLE IF NOT EXISTS agentx_run_event (
    run_id      VARCHAR(80) NOT NULL,
    sequence    BIGINT      NOT NULL,
    type        VARCHAR(64) NOT NULL,
    occurred_at BIGINT NOT NULL,
    text        TEXT,
    error       TEXT,
    data_json   TEXT,
    PRIMARY KEY (run_id, sequence),
    CONSTRAINT fk_agentx_run_event_run
        FOREIGN KEY (run_id) REFERENCES agentx_run (run_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS agentx_run_idempotency (
    session_id      VARCHAR(80)  NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    run_id          VARCHAR(80)  NOT NULL,
    created_at      BIGINT NOT NULL,
    PRIMARY KEY (session_id, idempotency_key),
    CONSTRAINT uk_agentx_run_idempotency_run UNIQUE (run_id),
    CONSTRAINT fk_agentx_idempotency_session
        FOREIGN KEY (session_id) REFERENCES agentx_session (session_id),
    CONSTRAINT fk_agentx_idempotency_run
        FOREIGN KEY (run_id) REFERENCES agentx_run (run_id)
);
