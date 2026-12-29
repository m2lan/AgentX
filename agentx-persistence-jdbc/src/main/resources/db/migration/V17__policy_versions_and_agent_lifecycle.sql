ALTER TABLE agentx_agent_definition
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE';

CREATE TABLE IF NOT EXISTS agentx_connector_access_policy (
    tenant_id          VARCHAR(128) NOT NULL,
    workspace_id       VARCHAR(128) NOT NULL,
    default_effect     VARCHAR(16)  NOT NULL,
    rules_json         TEXT         NOT NULL,
    revision           BIGINT       NOT NULL,
    latest_version     BIGINT       NOT NULL DEFAULT 0,
    published_version  BIGINT,
    published_revision BIGINT       NOT NULL DEFAULT 0,
    updated_at         BIGINT       NOT NULL,
    updated_by         VARCHAR(128) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id)
);

CREATE TABLE IF NOT EXISTS agentx_connector_access_policy_version (
    tenant_id       VARCHAR(128) NOT NULL,
    workspace_id    VARCHAR(128) NOT NULL,
    version         BIGINT       NOT NULL,
    source_revision BIGINT       NOT NULL,
    default_effect  VARCHAR(16)  NOT NULL,
    rules_json      TEXT         NOT NULL,
    published_at    BIGINT       NOT NULL,
    published_by    VARCHAR(128) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, version)
);
