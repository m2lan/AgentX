package com.agentx.platform.protocol;

import java.time.Instant;

public record AgentSummaryView(
    String agentId,
    String name,
    String description,
    long revision,
    long latestVersion,
    Long publishedVersion,
    boolean unpublishedChanges,
    Instant createdAt,
    Instant updatedAt,
    String updatedBy,
    String status
) {
}
