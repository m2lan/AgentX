package com.agentx.platform.core.session;

import java.time.Instant;
import java.util.Map;

public record AgentSession(
    String sessionId,
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    String title,
    Map<String, Object> context,
    Instant createdAt,
    Instant updatedAt
) {
}
