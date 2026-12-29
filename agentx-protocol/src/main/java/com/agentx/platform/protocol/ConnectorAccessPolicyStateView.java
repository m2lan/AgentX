package com.agentx.platform.protocol;

import java.time.Instant;

public record ConnectorAccessPolicyStateView(
    String tenantId,
    String workspaceId,
    ConnectorAccessPolicyView draft,
    long revision,
    long latestVersion,
    Long publishedVersion,
    boolean unpublishedChanges,
    Instant updatedAt,
    String updatedBy
) {
}
