package com.agentx.platform.protocol;

import java.time.Instant;

public record KnowledgeDocumentView(
    String documentId,
    String kbId,
    String filename,
    String mimeType,
    long sizeBytes,
    String contentSha256,
    String status,
    String errorCode,
    int attemptCount,
    Instant createdAt,
    Instant updatedAt,
    Instant indexedAt
) {
}
