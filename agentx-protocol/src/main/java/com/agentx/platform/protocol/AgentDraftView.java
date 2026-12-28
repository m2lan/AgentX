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
    String updatedBy
) {
}
