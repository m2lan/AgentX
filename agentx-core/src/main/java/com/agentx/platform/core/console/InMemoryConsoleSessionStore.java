package com.agentx.platform.core.console;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory session store for unit tests and non-Spring embeddings. Production
 * wiring uses the JDBC implementation.
 */
public final class InMemoryConsoleSessionStore implements ConsoleSessionStore {

    private final Map<String, ConsoleSession> sessions = new LinkedHashMap<>();

    @Override
    public synchronized void create(ConsoleSession session) {
        if (sessions.containsKey(session.sessionId())) {
            throw new IllegalArgumentException("Console session already exists");
        }
        sessions.put(session.sessionId(), session);
    }

    @Override
    public synchronized Optional<ConsoleSession> findById(String sessionId) {
        return Optional.ofNullable(sessions.get(sessionId));
    }

    @Override
    public synchronized void delete(String sessionId) {
        sessions.remove(sessionId);
    }

    @Override
    public synchronized int deleteExpired(Instant now) {
        int before = sessions.size();
        sessions.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        return before - sessions.size();
    }

    @Override
    public synchronized long countActive(ConsoleSessionKind kind, Instant now) {
        return sessions.values().stream()
            .filter(session -> session.kind() == kind)
            .filter(session -> session.expiresAt().isAfter(now))
            .count();
    }
}
