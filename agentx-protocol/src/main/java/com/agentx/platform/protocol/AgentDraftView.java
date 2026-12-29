package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

public record AgentDraftView(
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools,
    long revision,
    Instant updatedAt,
    String updatedBy,
    List<String> knowledgeBaseIds,
    int knowledgeTopK,
    double knowledgeMinScore,
    int knowledgeMaxContextChars
) {

    public AgentDraftView(
        String name,
        String description,
        String systemPrompt,
        String modelRef,
        List<String> tools,
        long revision,
        Instant updatedAt,
        String updatedBy
    ) {
        this(name, description, systemPrompt, modelRef, tools, revision,
            updatedAt, updatedBy, List.of(), 5, 0.0, 4_000);
    }
}
