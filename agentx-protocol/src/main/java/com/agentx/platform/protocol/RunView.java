package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

public record RunView(
    String runId,
    String sessionId,
    String status,
    String reply,
    String error,
    Instant createdAt,
    Instant completedAt,
    Long agentVersion,
    List<KnowledgeCitationView> citations
) {

    public RunView(
        String runId,
        String sessionId,
        String status,
        String reply,
        String error,
        Instant createdAt,
        Instant completedAt,
        Long agentVersion
    ) {
        this(runId, sessionId, status, reply, error, createdAt, completedAt,
            agentVersion, List.of());
    }
}
