CREATE TABLE IF NOT EXISTS agentx_knowledge_base (
    tenant_id          VARCHAR(128) NOT NULL,
    workspace_id       VARCHAR(128) NOT NULL,
    kb_id              VARCHAR(80)  NOT NULL,
    name               VARCHAR(200) NOT NULL,
    description        TEXT         NOT NULL,
    status             VARCHAR(16)  NOT NULL,
    chunk_config_json  TEXT         NOT NULL,
    allowed_roles_json TEXT         NOT NULL,
    embedding_model    VARCHAR(200) NOT NULL,
    revision           BIGINT       NOT NULL,
    created_at         BIGINT       NOT NULL,
    created_by         VARCHAR(128) NOT NULL,
    updated_at         BIGINT       NOT NULL,
    updated_by         VARCHAR(128) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, kb_id),
    CONSTRAINT chk_agentx_knowledge_base_status
        CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_base_scope
    ON agentx_knowledge_base (tenant_id, workspace_id, updated_at, kb_id);

CREATE TABLE IF NOT EXISTS agentx_knowledge_document (
    document_id        VARCHAR(80)  NOT NULL PRIMARY KEY,
    tenant_id          VARCHAR(128) NOT NULL,
    workspace_id       VARCHAR(128) NOT NULL,
    kb_id              VARCHAR(80)  NOT NULL,
    filename           VARCHAR(255) NOT NULL,
    mime_type          VARCHAR(128) NOT NULL,
    size_bytes         BIGINT       NOT NULL,
    content_sha256     VARCHAR(64)  NOT NULL,
    raw_content_blob   BYTEA,
    status             VARCHAR(16)  NOT NULL,
    error_code         VARCHAR(64),
    lease_owner        VARCHAR(128),
    lease_expires_at   BIGINT,
    attempt_count      INT          NOT NULL DEFAULT 0,
    created_at         BIGINT       NOT NULL,
    updated_at         BIGINT       NOT NULL,
    indexed_at         BIGINT,
    CONSTRAINT uq_agentx_knowledge_document_sha
        UNIQUE (tenant_id, workspace_id, kb_id, content_sha256),
    CONSTRAINT chk_agentx_knowledge_document_status
        CHECK (status IN (
            'PENDING', 'PARSING', 'CHUNKING', 'INDEXING', 'READY', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_document_scope
    ON agentx_knowledge_document (tenant_id, workspace_id, kb_id, created_at, document_id);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_document_claim
    ON agentx_knowledge_document (status, lease_expires_at, created_at, document_id);

CREATE TABLE IF NOT EXISTS agentx_knowledge_chunk (
    chunk_id           VARCHAR(80)  NOT NULL PRIMARY KEY,
    tenant_id          VARCHAR(128) NOT NULL,
    workspace_id       VARCHAR(128) NOT NULL,
    kb_id              VARCHAR(80)  NOT NULL,
    document_id        VARCHAR(80)  NOT NULL,
    parent_chunk_id    VARCHAR(80),
    chunk_index        INT          NOT NULL,
    heading_path       TEXT         NOT NULL,
    locator            VARCHAR(255) NOT NULL,
    content            TEXT         NOT NULL,
    token_estimate     INT          NOT NULL,
    enabled            BOOLEAN      NOT NULL DEFAULT TRUE,
    content_sha256     VARCHAR(64)  NOT NULL,
    created_at         BIGINT       NOT NULL,
    updated_at         BIGINT       NOT NULL,
    CONSTRAINT uq_agentx_knowledge_chunk_index
        UNIQUE (document_id, chunk_index)
);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_chunk_scope
    ON agentx_knowledge_chunk
       (tenant_id, workspace_id, kb_id, document_id, chunk_index, chunk_id);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_chunk_parent
    ON agentx_knowledge_chunk (parent_chunk_id);
