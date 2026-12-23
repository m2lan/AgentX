package com.agentx.platform.core.session;

import java.util.Optional;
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
}
