package com.agentx.platform.core.session;

import java.util.Optional;

public interface SessionRepository {

    AgentSession save(AgentSession session);

    Optional<AgentSession> findById(String sessionId);
}
