CREATE TABLE IF NOT EXISTS agentx_oauth_authorization_state (
    state_id         VARCHAR(128)  NOT NULL PRIMARY KEY,
    provider         VARCHAR(64)   NOT NULL,
    tenant_id        VARCHAR(128)  NOT NULL,
    workspace_id     VARCHAR(128)  NOT NULL,
    agent_id         VARCHAR(128)  NOT NULL,
    external_user_id VARCHAR(128)  NOT NULL,
    redirect_uri     VARCHAR(1024) NOT NULL,
    code_verifier    VARCHAR(256)  NOT NULL,
    expires_at       BIGINT        NOT NULL,
    created_at       BIGINT        NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_agentx_oauth_state_expires
    ON agentx_oauth_authorization_state (expires_at);

CREATE TABLE IF NOT EXISTS agentx_oauth_user_connection (
    provider                  VARCHAR(64)  NOT NULL,
    tenant_id                 VARCHAR(128) NOT NULL,
    workspace_id              VARCHAR(128) NOT NULL,
    agent_id                  VARCHAR(128) NOT NULL,
    external_user_id          VARCHAR(128) NOT NULL,
    access_token_ciphertext   TEXT         NOT NULL,
    refresh_token_ciphertext  TEXT         NOT NULL,
    access_expires_at         BIGINT       NOT NULL,
    scopes                    VARCHAR(2048) NOT NULL,
    connected_at              BIGINT       NOT NULL,
    updated_at                BIGINT       NOT NULL,
    PRIMARY KEY (provider, tenant_id, workspace_id, agent_id, external_user_id)
);
