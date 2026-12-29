package com.agentx.platform.protocol;

import java.util.List;

public record KnowledgeBaseRequest(
    String name,
    String description,
    Integer maxParentChars,
    Integer maxChildChars,
    Integer overlapChars,
    List<String> allowedRoles,
    Long expectedRevision
) {

    public KnowledgeBaseRequest(
        String name,
        String description,
        Integer maxParentChars,
        Integer maxChildChars,
        Integer overlapChars,
        List<String> allowedRoles
    ) {
        this(name, description, maxParentChars, maxChildChars, overlapChars, allowedRoles, null);
    }
}
