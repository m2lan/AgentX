package com.agentx.platform.core.agent;

import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Normalized mutable draft content. Revision and actor metadata are assigned
 * by the service and store, never accepted from a client body.
 */
public record AgentDraftInput(
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools,
    List<String> knowledgeBaseIds,
    int knowledgeTopK,
    double knowledgeMinScore,
    int knowledgeMaxContextChars
) {

    private static final Pattern KB_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$");

    public AgentDraftInput {
        description = description == null ? "" : description;
        tools = tools == null ? List.of() : List.copyOf(tools);
        knowledgeBaseIds = normalizeIds(knowledgeBaseIds);
        if (knowledgeTopK < 1 || knowledgeTopK > 20) {
            throw new IllegalArgumentException("knowledgeTopK must be between 1 and 20");
        }
        if (!Double.isFinite(knowledgeMinScore)
            || knowledgeMinScore < 0.0 || knowledgeMinScore > 1.0) {
            throw new IllegalArgumentException("knowledgeMinScore must be between 0 and 1");
        }
        if (knowledgeMaxContextChars < 256 || knowledgeMaxContextChars > 20_000) {
            throw new IllegalArgumentException(
                "knowledgeMaxContextChars must be between 256 and 20000");
        }
    }

    public AgentDraftInput(
        String name,
        String description,
        String systemPrompt,
        String modelRef,
        List<String> tools
    ) {
        this(name, description, systemPrompt, modelRef, tools, List.of(), 5, 0.0, 4_000);
    }

    static List<String> normalizeIds(List<String> ids) {
        TreeSet<String> sorted = new TreeSet<>();
        if (ids != null) {
            for (String id : ids) {
                if (id == null || !KB_ID.matcher(id).matches()) {
                    throw new IllegalArgumentException(
                        "knowledgeBaseIds contains an invalid id");
                }
                sorted.add(id);
            }
        }
        if (sorted.size() > 16) {
            throw new IllegalArgumentException(
                "At most 16 knowledge bases can be bound");
        }
        return List.copyOf(sorted);
    }
}
