package com.agentx.platform.protocol;

import java.util.List;

public record KnowledgeBaseRequest(
    String name,
    String description,
    Integer maxParentChars,
    Integer maxChildChars,
    Integer overlapChars,
    List<String> allowedRoles
) {
}
