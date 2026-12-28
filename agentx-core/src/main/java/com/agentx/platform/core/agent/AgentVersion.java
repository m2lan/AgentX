package com.agentx.platform.core.agent;

import com.agentx.platform.core.runtime.AgentRunConfiguration;

import java.time.Instant;
import java.util.List;

/**
 * Immutable published snapshot of an agent configuration. Versions are only
 * appended and are never overwritten.
 */
public record AgentVersion(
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

    public AgentVersion {
        description = description == null ? "" : description;
        tools = tools == null ? List.of() : List.copyOf(tools);
    }

    public AgentRunConfiguration runConfiguration() {
        return AgentRunConfiguration.of(version, systemPrompt, modelRef, tools);
    }
}
