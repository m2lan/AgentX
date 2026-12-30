CREATE TABLE IF NOT EXISTS agentx_oidc_auth_state (
    state_sha256           VARCHAR(64)   NOT NULL PRIMARY KEY,
    nonce                  VARCHAR(128)  NOT NULL,
    code_verifier          VARCHAR(128)  NOT NULL,
    redirect_uri           VARCHAR(2048) NOT NULL,
    browser_binding_sha256 VARCHAR(64)   NOT NULL,
    expires_at             BIGINT        NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_agentx_oidc_auth_state_expiry
    ON agentx_oidc_auth_state (expires_at);
