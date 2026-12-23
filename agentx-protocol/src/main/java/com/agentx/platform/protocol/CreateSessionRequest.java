package com.agentx.platform.protocol;

import java.util.Map;

public record CreateSessionRequest(
    String title,
    Map<String, Object> context
) {
}
