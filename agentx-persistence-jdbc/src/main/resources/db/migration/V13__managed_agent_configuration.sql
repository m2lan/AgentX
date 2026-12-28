ALTER TABLE agentx_run ADD COLUMN agent_version BIGINT;

CREATE TABLE IF NOT EXISTS agentx_agent_definition (
    tenant_id          VARCHAR(128) NOT NULL,
    workspace_id       VARCHAR(128) NOT NULL,
    agent_id           VARCHAR(80)  NOT NULL,
    name               VARCHAR(200) NOT NULL,
    description        TEXT         NOT NULL,
    system_prompt      TEXT         NOT NULL,
    model_ref          VARCHAR(128) NOT NULL,
    tools_json         TEXT         NOT NULL,
    revision           BIGINT       NOT NULL,
    latest_version     BIGINT       NOT NULL DEFAULT 0,
    published_version  BIGINT,
    published_revision BIGINT       NOT NULL DEFAULT 0,
    created_at         BIGINT       NOT NULL,
    created_by         VARCHAR(128) NOT NULL,
    updated_at         BIGINT       NOT NULL,
    updated_by         VARCHAR(128) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, agent_id)
);

CREATE INDEX IF NOT EXISTS idx_agentx_agent_definition_scope
    ON agentx_agent_definition (tenant_id, workspace_id, updated_at, agent_id);

CREATE TABLE IF NOT EXISTS agentx_agent_version (
    tenant_id      VARCHAR(128) NOT NULL,
    workspace_id   VARCHAR(128) NOT NULL,
    agent_id       VARCHAR(80)  NOT NULL,
    version        BIGINT       NOT NULL,
    source_revision BIGINT      NOT NULL,
    name           VARCHAR(200) NOT NULL,
    description    TEXT         NOT NULL,
    system_prompt  TEXT         NOT NULL,
    model_ref      VARCHAR(128) NOT NULL,
    tools_json     TEXT         NOT NULL,
    published_at   BIGINT       NOT NULL,
    published_by   VARCHAR(128) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, agent_id, version)
);
