package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

public record AgentVersionView(
    long version,
    long sourceRevision,
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools,
    Instant publishedAt,
    String publishedBy,
    List<String> knowledgeBaseIds,
    int knowledgeTopK,
    double knowledgeMinScore,
    int knowledgeMaxContextChars
) {

    public AgentVersionView(
        long version,
        long sourceRevision,
        String name,
        String description,
        String systemPrompt,
        String modelRef,
        List<String> tools,
        Instant publishedAt,
        String publishedBy
    ) {
        this(version, sourceRevision, name, description, systemPrompt,
            modelRef, tools, publishedAt, publishedBy,
            List.of(), 5, 0.0, 4_000);
    }
}
