package com.agentx.platform.core.knowledge.search;

import java.time.Instant;
import java.util.Map;

/**
 * Authorized candidate emitted only after every security and status predicate
 * has been applied by the storage query. The hybrid engine scores this bounded
 * set and never receives unauthorized chunks.
 */
public record KnowledgeSearchCandidate(
    String chunkId,
    String parentChunkId,
    String tenantId,
    String workspaceId,
    String kbId,
    String documentId,
    String documentName,
    String headingPath,
    String locator,
    String content,
    String parentContent,
    String embeddingModel,
    int dimensions,
    float[] embedding,
    int tokenCount,
    Map<String, Integer> termCounts,
    String contentSha256,
    Instant indexedAt
) {

    public KnowledgeSearchCandidate {
        headingPath = headingPath == null ? "" : headingPath;
        locator = locator == null ? "" : locator;
        content = content == null ? "" : content;
        parentContent = parentContent == null ? "" : parentContent;
        embedding = embedding == null ? new float[0] : embedding.clone();
        termCounts = termCounts == null ? Map.of() : Map.copyOf(termCounts);
    }

    @Override
    public float[] embedding() {
        return embedding.clone();
    }
}
