CREATE TABLE IF NOT EXISTS agentx_schema_migration_history (
    version     INT          NOT NULL PRIMARY KEY,
    resource    VARCHAR(255) NOT NULL,
    checksum    CHAR(64)     NOT NULL,
    recorded_at BIGINT       NOT NULL
);
