package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.Map;

public record SessionView(
    String sessionId,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    String title,
    Map<String, Object> context,
    Instant createdAt,
    Instant updatedAt
) {
}
