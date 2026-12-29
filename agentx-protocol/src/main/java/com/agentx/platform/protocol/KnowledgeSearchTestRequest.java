package com.agentx.platform.protocol;

import java.util.List;

public record KnowledgeSearchTestRequest(
    String query,
    Integer topK,
    Double minScore,
    Integer maxContextChars,
    List<String> roles
) {
}
