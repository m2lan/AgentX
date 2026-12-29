package com.agentx.platform.core.knowledge;

import java.time.Instant;

public record KnowledgeChunk(
    String chunkId,
    String tenantId,
    String workspaceId,
    String kbId,
    String documentId,
    String parentChunkId,
    int chunkIndex,
    String headingPath,
    String locator,
    String content,
    int tokenEstimate,
    boolean enabled,
    String contentSha256,
    Instant createdAt,
    Instant updatedAt
) {

    public KnowledgeChunk {
        headingPath = headingPath == null ? "" : headingPath;
        locator = locator == null ? "" : locator;
        content = content == null ? "" : content;
        if (chunkIndex < 0) {
            throw new IllegalArgumentException("chunkIndex must not be negative");
        }
        if (tokenEstimate < 0) {
            throw new IllegalArgumentException("tokenEstimate must not be negative");
        }
    }
}
