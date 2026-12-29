package com.agentx.platform.core.knowledge.search;

import java.time.Instant;
import java.util.Map;

/**
 * Persistable retrieval index for one child (or leaf) chunk. Vectors are
 * server-only and never returned to clients or written to audit tables.
 */
public record KnowledgeChunkIndexEntry(
    String chunkId,
    String tenantId,
    String workspaceId,
    String kbId,
    String documentId,
    boolean enabled,
    String embeddingModel,
    int dimensions,
    float[] embedding,
    int tokenCount,
    Map<String, Integer> termCounts,
    String contentSha256,
    Instant indexedAt
) {

    public KnowledgeChunkIndexEntry {
        if (embedding == null || embedding.length == 0 || embedding.length != dimensions) {
            throw new IllegalArgumentException("embedding dimension does not match dimensions");
        }
        embedding = embedding.clone();
        termCounts = termCounts == null ? Map.of() : Map.copyOf(termCounts);
    }

    @Override
    public float[] embedding() {
        return embedding.clone();
    }
}
