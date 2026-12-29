package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

/**
 * Public knowledge-base metadata. Provider endpoints and credentials are never
 * part of this view.
 */
public record KnowledgeBaseView(
    String kbId,
    String name,
    String description,
    String status,
    int maxParentChars,
    int maxChildChars,
    int overlapChars,
    List<String> allowedRoles,
    String embeddingModel,
    long revision,
    Instant createdAt,
    String createdBy,
    Instant updatedAt,
    String updatedBy
) {
}
