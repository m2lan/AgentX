package com.agentx.platform.core.console;

import java.time.Instant;
import java.util.Optional;

/**
 * Durable port for console sessions. The opaque session id is the cookie value;
 * implementations must not persist credentials or store the raw cookie in logs.
 */
public interface ConsoleSessionStore {

    void create(ConsoleSession session);

    Optional<ConsoleSession> findById(String sessionId);

    void delete(String sessionId);

    int deleteExpired(Instant now);

    long countActive(ConsoleSessionKind kind, Instant now);
}
