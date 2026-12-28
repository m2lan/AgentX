package com.agentx.platform.protocol;

import java.time.Instant;

public record RunView(
    String runId,
    String sessionId,
    String status,
    String reply,
    String error,
    Instant createdAt,
    Instant completedAt,
    Long agentVersion
) {
}
