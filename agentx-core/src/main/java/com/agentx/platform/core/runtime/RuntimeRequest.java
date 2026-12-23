package com.agentx.platform.core.runtime;

import java.util.Map;

public record RuntimeRequest(
    String runId,
    String sessionId,
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    String input,
    Map<String, Object> context
) {
}
