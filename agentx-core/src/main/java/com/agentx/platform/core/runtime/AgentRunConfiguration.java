package com.agentx.platform.core.runtime;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Immutable configuration a managed run must execute with. It is resolved from
 * a published agent version at run creation and reloaded by version in the
 * worker; it is never accepted from the request body or model output.
 */
public record AgentRunConfiguration(
    long version,
    String systemPrompt,
    String modelRef,
    Set<String> readOnlyToolNames
) {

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
            readOnlyToolNames == null ? Set.of() : Set.copyOf(readOnlyToolNames)
        );
    }
}
