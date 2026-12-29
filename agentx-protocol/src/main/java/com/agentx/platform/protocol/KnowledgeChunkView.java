package com.agentx.platform.protocol;

import java.time.Instant;

public record KnowledgeChunkView(
    String chunkId,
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
}
