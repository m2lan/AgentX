package com.agentx.platform.core.run;

import java.time.Instant;

public record AgentRun(
    String runId,
    String sessionId,
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    String input,
    RunStatus status,
    String reply,
    String error,
    Instant createdAt,
    Instant completedAt
) {

    public AgentRun withStatus(RunStatus newStatus, String newReply, String newError, Instant completionTime) {
        return new AgentRun(
            runId,
            sessionId,
            tenantId,
            workspaceId,
            externalUserId,
            agentId,
            input,
            newStatus,
            newReply,
            newError,
            createdAt,
            completionTime
        );
    }
}
