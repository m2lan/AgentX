package com.agentx.platform.protocol;

import java.util.List;

public record UpdateAgentDraftRequest(
    Long revision,
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools
) {
}
