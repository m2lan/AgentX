package com.agentx.platform.core.agent;

import java.util.List;

/**
 * Normalized mutable draft content. Revision and actor metadata are assigned
 * by the service and store, never accepted from a client body.
 */
public record AgentDraftInput(
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools
) {

    public AgentDraftInput {
        description = description == null ? "" : description;
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}
