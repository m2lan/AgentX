package com.agentx.platform.core.session;

import java.util.Optional;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class InMemorySessionRepository implements SessionRepository {

    private final ConcurrentMap<String, AgentSession> sessions = new ConcurrentHashMap<>();

    @Override
    public AgentSession create(AgentSession session) {
        if (sessions.putIfAbsent(session.sessionId(), session) != null) {
            throw new IllegalStateException("Session already exists: " + session.sessionId());
        }
        return session;
    }

    @Override
    public Optional<AgentSession> findById(String sessionId) {
        return Optional.ofNullable(sessions.get(sessionId));
    }

    @Override
    public AgentSession updateTitle(String sessionId, String title, Instant updatedAt) {
        AgentSession updated = sessions.computeIfPresent(sessionId, (id, current) ->
            new AgentSession(
                current.sessionId(),
                current.tenantId(),
                current.workspaceId(),
                current.externalUserId(),
                current.agentId(),
                title,
                current.context(),
                current.createdAt(),
                updatedAt));
        if (updated == null) {
            throw new IllegalStateException("Session not found: " + sessionId);
        }
        return updated;
    }

    @Override
    public List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit
    ) {
        return listOwned(
            tenantId, workspaceId, externalUserId, agentId,
            beforeUpdatedAt, beforeSessionId, limit, null);
    }

    @Override
    public List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit,
        String titleContains
    ) {
        return listOwned(
            tenantId, workspaceId, externalUserId, agentId,
            beforeUpdatedAt, beforeSessionId, limit, titleContains, null);
    }

    @Override
    public List<AgentSession> listOwned(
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

    @Override
    public List<AgentSession> listOwned(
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
        return sessions.values().stream()
            .filter(session -> session.tenantId().equals(tenantId)
                && session.workspaceId().equals(workspaceId)
                && session.externalUserId().equals(externalUserId)
                && session.agentId().equals(agentId))
            .filter(session -> titleContains == null
                || (session.title() != null
                    && session.title().toLowerCase(Locale.ROOT).contains(titleContains)))
            .filter(session -> updatedAfter == null
                || session.updatedAt().isAfter(updatedAfter))
            .filter(session -> updatedBefore == null
                || session.updatedAt().isBefore(updatedBefore))
            .filter(session -> beforeUpdatedAt == null
                || session.updatedAt().isBefore(beforeUpdatedAt)
                || (session.updatedAt().equals(beforeUpdatedAt)
                    && session.sessionId().compareTo(beforeSessionId) < 0))
            .sorted(Comparator.comparing(AgentSession::updatedAt)
                .thenComparing(AgentSession::sessionId).reversed())
            .limit(limit)
            .toList();
    }
}
