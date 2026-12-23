package com.agentx.platform.core.session;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class SessionService {

    private final SessionRepository sessions;
    private final Clock clock;

    public SessionService(SessionRepository sessions, Clock clock) {
        this.sessions = sessions;
        this.clock = clock;
    }

    public AgentSession create(Principal principal, String requestedTitle, Map<String, Object> context) {
        Instant now = clock.instant();
        String title = requestedTitle == null || requestedTitle.isBlank() ? "新会话" : requestedTitle.strip();
        if (title.length() > 200) {
            throw PlatformException.invalid("title must be at most 200 characters");
        }
        Map<String, Object> contextCopy;
        try {
            contextCopy = context == null ? Map.of() : Map.copyOf(context);
        } catch (NullPointerException e) {
            throw PlatformException.invalid("context must not contain null keys or values");
        }
        AgentSession session = new AgentSession(
            "sess_" + UUID.randomUUID().toString().replace("-", ""),
            principal.tenantId(),
            principal.workspaceId(),
            principal.externalUserId(),
            principal.agentId(),
            title,
            contextCopy,
            now,
            now
        );
        return sessions.create(session);
    }

    /**
     * Returns a session only when every ownership dimension matches. Missing and
     * foreign sessions are indistinguishable to the caller.
     */
    public AgentSession requireOwned(Principal principal, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw PlatformException.notFound("Session not found");
        }
        AgentSession session = sessions.findById(sessionId)
            .orElseThrow(() -> PlatformException.notFound("Session not found"));
        boolean owned = session.tenantId().equals(principal.tenantId())
            && session.workspaceId().equals(principal.workspaceId())
            && session.externalUserId().equals(principal.externalUserId())
            && session.agentId().equals(principal.agentId());
        if (!owned) {
            throw PlatformException.notFound("Session not found");
        }
        return session;
    }

    /**
     * Internal lookup for a run that was already authorized and queued under
     * this session. HTTP callers must use {@link #requireOwned(Principal, String)}.
     */
    public AgentSession requireExisting(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw PlatformException.notFound("Session not found");
        }
        return sessions.findById(sessionId)
            .orElseThrow(() -> PlatformException.notFound("Session not found"));
    }
}
