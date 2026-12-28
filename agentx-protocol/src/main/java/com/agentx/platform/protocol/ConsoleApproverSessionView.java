package com.agentx.platform.protocol;

import java.time.Instant;

public record ConsoleApproverSessionView(
    String username,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    String csrfToken,
    Instant expiresAt
) {
}
