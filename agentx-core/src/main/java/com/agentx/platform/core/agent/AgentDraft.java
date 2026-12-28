package com.agentx.platform.core.agent;

import java.time.Instant;
import java.util.List;

/**
 * Mutable draft of one agent in one tenant/workspace. Revision increases on
 * every save and is checked by conditional writes.
 */
public record AgentDraft(
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools,
    long revision,
    Instant updatedAt,
    String updatedBy
) {

    public AgentDraft {
        description = description == null ? "" : description;
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}
