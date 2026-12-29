package com.agentx.platform.protocol;

import java.util.List;

public record CreateAgentRequest(
    String agentId,
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools,
    List<String> knowledgeBaseIds,
    Integer knowledgeTopK,
    Double knowledgeMinScore,
    Integer knowledgeMaxContextChars
) {

    public CreateAgentRequest(
        String agentId,
        String name,
        String description,
        String systemPrompt,
        String modelRef,
        List<String> tools
    ) {
        this(agentId, name, description, systemPrompt, modelRef, tools,
            List.of(), 5, 0.0, 4_000);
    }
}
