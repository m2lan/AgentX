package com.agentx.platform.persistence.jdbc;

/**
 * Validated pgvector index tuning. The embedding dimension is fixed by the
 * {@code vector(N)} column type and must match the active embedding client.
 */
public record PgVectorIndexConfig(
    int dimensions,
    int hnswM,
    int hnswEfConstruction,
    int efSearch,
    boolean iterativeScan,
    int maxScanTuples,
    boolean exactFallback
) {

    public PgVectorIndexConfig {
        if (dimensions < 1 || dimensions > 4096) {
            throw new IllegalArgumentException("pgvector dimensions must be between 1 and 4096");
        }
        if (hnswM < 2 || hnswM > 100) {
            throw new IllegalArgumentException("pgvector hnsw-m must be between 2 and 100");
        }
        if (hnswEfConstruction < 4 || hnswEfConstruction > 1000) {
            throw new IllegalArgumentException(
                "pgvector hnsw-ef-construction must be between 4 and 1000");
        }
        if (efSearch < 1 || efSearch > 1000) {
            throw new IllegalArgumentException("pgvector ef-search must be between 1 and 1000");
        }
        if (maxScanTuples < 1) {
            throw new IllegalArgumentException("pgvector max-scan-tuples must be positive");
        }
    }
}
