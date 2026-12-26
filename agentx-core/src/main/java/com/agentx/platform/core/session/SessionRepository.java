package com.agentx.platform.core.session;

import java.util.Optional;
import java.util.List;
import java.time.Instant;

public interface SessionRepository {

    AgentSession create(AgentSession session);

    Optional<AgentSession> findById(String sessionId);

    /**
     * Returns sessions owned by exactly this four-dimensional principal,
     * ordered by (updatedAt DESC, sessionId DESC), optionally after a keyset.
     */
    List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit
    );
}
