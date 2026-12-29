package com.agentx.platform.core.knowledge;

import java.time.Instant;

public record KnowledgeDocument(
    String documentId,
    String tenantId,
    String workspaceId,
    String kbId,
    String filename,
    String mimeType,
    long sizeBytes,
    String contentSha256,
    byte[] rawContent,
    DocumentStatus status,
    String errorCode,
    String leaseOwner,
    Instant leaseExpiresAt,
    int attemptCount,
    Instant createdAt,
    Instant updatedAt,
    Instant indexedAt
) {

    public KnowledgeDocument {
        rawContent = rawContent == null ? null : rawContent.clone();
    }

    @Override
    public byte[] rawContent() {
        return rawContent == null ? null : rawContent.clone();
    }
}
