CREATE TABLE IF NOT EXISTS agentx_knowledge_base_role (
    tenant_id     VARCHAR(128) NOT NULL,
    workspace_id  VARCHAR(128) NOT NULL,
    kb_id         VARCHAR(80)  NOT NULL,
    role          VARCHAR(64)  NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, kb_id, role)
);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_base_role_lookup
    ON agentx_knowledge_base_role (tenant_id, workspace_id, kb_id, role);

CREATE TABLE IF NOT EXISTS agentx_knowledge_chunk_index (
    chunk_id         VARCHAR(80)  NOT NULL PRIMARY KEY,
    tenant_id        VARCHAR(128) NOT NULL,
    workspace_id     VARCHAR(128) NOT NULL,
    kb_id            VARCHAR(80)  NOT NULL,
    document_id      VARCHAR(80)  NOT NULL,
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    embedding_model  VARCHAR(200) NOT NULL,
    dimensions       INT          NOT NULL,
    embedding_json   TEXT         NOT NULL,
    token_count      INT          NOT NULL,
    term_counts_json TEXT         NOT NULL,
    content_sha256   VARCHAR(64)  NOT NULL,
    indexed_at       BIGINT       NOT NULL,
    updated_at       BIGINT       NOT NULL,
    CONSTRAINT uq_agentx_knowledge_chunk_index_document
        UNIQUE (document_id, chunk_id)
);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_chunk_index_filter
    ON agentx_knowledge_chunk_index
       (tenant_id, workspace_id, kb_id, enabled, document_id, chunk_id);

CREATE INDEX IF NOT EXISTS idx_agentx_knowledge_chunk_index_document
    ON agentx_knowledge_chunk_index (document_id);
