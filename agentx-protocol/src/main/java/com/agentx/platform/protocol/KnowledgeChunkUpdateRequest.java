package com.agentx.platform.protocol;

public record KnowledgeChunkUpdateRequest(
    Boolean enabled,
    String content
) {
}
