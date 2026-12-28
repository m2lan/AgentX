package com.agentx.platform.core.session;

import java.util.Optional;
import java.util.List;
import java.time.Instant;

public interface SessionRepository {

    AgentSession create(AgentSession session);

    Optional<AgentSession> findById(String sessionId);

    /**
     * Updates only the title and updatedAt of an existing session. Ownership
     * and other metadata are never changed by this storage operation.
     */
    AgentSession updateTitle(String sessionId, String title, Instant updatedAt);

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

    /**
     * Same owned keyset read, optionally restricted to a case-insensitive
     * literal substring of the title before ordering and limiting.
     */
    default List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit,
        String titleContains
    ) {
        if (titleContains == null) {
            return listOwned(
                tenantId, workspaceId, externalUserId, agentId,
                beforeUpdatedAt, beforeSessionId, limit);
        }
        throw new UnsupportedOperationException("Session title filtering is not supported");
    }

    /**
     * Same owned keyset read, optionally narrowed by the existing title
     * substring and a strict lower bound on updatedAt before limiting.
     */
    default List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit,
        String titleContains,
        Instant updatedAfter
    ) {
        return listOwned(
            tenantId, workspaceId, externalUserId, agentId,
            beforeUpdatedAt, beforeSessionId, limit, titleContains,
            updatedAfter, null);
    }

    /**
     * Same owned keyset read, optionally narrowed by title and strict
     * updatedAt lower/upper bounds before limiting.
     */
    default List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit,
        String titleContains,
        Instant updatedAfter,
        Instant updatedBefore
    ) {
        if (updatedAfter == null && updatedBefore == null) {
            return listOwned(
                tenantId, workspaceId, externalUserId, agentId,
                beforeUpdatedAt, beforeSessionId, limit, titleContains);
        }
        throw new UnsupportedOperationException(
            "Session updatedAt range filtering is not supported");
    }
}
