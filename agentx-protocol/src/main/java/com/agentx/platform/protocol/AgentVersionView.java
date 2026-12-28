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
    String publishedBy
) {
}
