package com.agentx.platform.protocol;

import java.time.Instant;

public record AgentView(
    String agentId,
    AgentDraftView draft,
    AgentVersionView published,
    long latestVersion,
    Long publishedVersion,
    boolean unpublishedChanges,
    Instant createdAt,
    String createdBy,
    String status
) {
}
