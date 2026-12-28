package com.agentx.platform.protocol;

import java.util.List;

public record CreateAgentRequest(
    String agentId,
    String name,
    String description,
    String systemPrompt,
    String modelRef,
    List<String> tools
) {
}
