package com.agentx.platform.core.runtime;

import com.agentx.platform.core.knowledge.search.KnowledgeSearchOptions;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Immutable configuration a managed run must execute with. It is resolved from
 * a published agent version at run creation and reloaded by version in the
 * worker; it is never accepted from the request body or model output.
 */
public record AgentRunConfiguration(
    long version,
    String systemPrompt,
    String modelRef,
    Set<String> readOnlyToolNames,
    Set<String> knowledgeBaseIds,
    int knowledgeTopK,
    double knowledgeMinScore,
    int knowledgeMaxContextChars
) {

    private static final Pattern KB_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$");

    public AgentRunConfiguration {
        if (version < 1) {
            throw new IllegalArgumentException("version must be positive");
        }
        if (systemPrompt == null || systemPrompt.isBlank()) {
            throw new IllegalArgumentException("systemPrompt must not be blank");
        }
        if (modelRef == null || modelRef.isBlank()) {
            throw new IllegalArgumentException("modelRef must not be blank");
        }
        readOnlyToolNames = readOnlyToolNames == null
            ? Set.of()
            : Set.copyOf(new LinkedHashSet<>(readOnlyToolNames));
        TreeSet<String> knowledge = new TreeSet<>();
        if (knowledgeBaseIds != null) {
            for (String kbId : knowledgeBaseIds) {
                if (kbId == null || !KB_ID.matcher(kbId).matches()) {
                    throw new IllegalArgumentException(
                        "knowledgeBaseIds contains an invalid id");
                }
                knowledge.add(kbId);
            }
        }
        if (knowledge.size() > 16) {
            throw new IllegalArgumentException(
                "At most 16 knowledge bases can be bound");
        }
        knowledgeBaseIds = Set.copyOf(knowledge);
        new KnowledgeSearchOptions(
            knowledgeTopK, knowledgeMinScore, knowledgeMaxContextChars,
            60, 5_000, 50);
    }

    public AgentRunConfiguration(
        long version,
        String systemPrompt,
        String modelRef,
        Set<String> readOnlyToolNames
    ) {
        this(version, systemPrompt, modelRef, readOnlyToolNames,
            Set.of(), 5, 0.0, 4_000);
    }

    public static AgentRunConfiguration of(
        long version,
        String systemPrompt,
        String modelRef,
        List<String> readOnlyToolNames
    ) {
        return new AgentRunConfiguration(
            version,
            systemPrompt,
            modelRef,
            readOnlyToolNames == null ? Set.of() : Set.copyOf(readOnlyToolNames),
            Set.of(), 5, 0.0, 4_000
        );
    }

    public static AgentRunConfiguration of(
        long version,
        String systemPrompt,
        String modelRef,
        List<String> readOnlyToolNames,
        List<String> knowledgeBaseIds,
        int knowledgeTopK,
        double knowledgeMinScore,
        int knowledgeMaxContextChars
    ) {
        return new AgentRunConfiguration(
            version,
            systemPrompt,
            modelRef,
            readOnlyToolNames == null ? Set.of() : Set.copyOf(readOnlyToolNames),
            knowledgeBaseIds == null ? Set.of() : Set.copyOf(knowledgeBaseIds),
            knowledgeTopK,
            knowledgeMinScore,
            knowledgeMaxContextChars
        );
    }

    public KnowledgeSearchOptions knowledgeSearchOptions() {
        return new KnowledgeSearchOptions(
            knowledgeTopK, knowledgeMinScore, knowledgeMaxContextChars,
            60, 5_000, 50);
    }
}
