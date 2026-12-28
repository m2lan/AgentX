package com.agentx.platform.core.session;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class SessionService {

    private static final int DEFAULT_PAGE_LIMIT = 50;
    private static final int MAX_PAGE_LIMIT = 200;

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
     * Renames an owned session and moves its updatedAt to the current clock.
     * The title is trimmed and must be non-blank and at most 200 characters;
     * ownership, context, createdAt and all other dimensions are unchanged.
     */
    public AgentSession rename(Principal principal, String sessionId, String requestedTitle) {
        AgentSession session = requireOwned(principal, sessionId);
        if (requestedTitle == null || requestedTitle.isBlank()) {
            throw PlatformException.invalid("title must not be blank");
        }
        String title = requestedTitle.strip();
        if (title.length() > 200) {
            throw PlatformException.invalid("title must be at most 200 characters");
        }
        if (title.equals(session.title())) {
            return session;
        }
        return sessions.updateTitle(sessionId, title, clock.instant());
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

    /**
     * Lists sessions only within the authenticated principal's exact
     * tenant/workspace/agent/externalUserId scope, newest first. The opaque
     * keyset cursor is validated here and never widens the scope.
     */
    public SessionPage list(Principal principal, Integer requestedLimit, String cursor) {
        return list(principal, requestedLimit, cursor, null);
    }

    /**
     * Lists the caller's sessions, optionally narrowed by a trimmed literal
     * title substring (1..100 characters, case-insensitive) before keyset
     * pagination so cursors stay within the filtered sequence.
     */
    public SessionPage list(
        Principal principal,
        Integer requestedLimit,
        String cursor,
        String requestedTitle
    ) {
        return list(principal, requestedLimit, cursor, requestedTitle, null);
    }

    /**
     * Lists the caller's sessions with the existing title and keyset filters,
     * optionally restricted to sessions updated strictly after an instant.
     */
    public SessionPage list(
        Principal principal,
        Integer requestedLimit,
        String cursor,
        String requestedTitle,
        Instant updatedAfter
    ) {
        return list(
            principal, requestedLimit, cursor, requestedTitle, updatedAfter, null);
    }

    /**
     * Lists the caller's sessions with the existing title and keyset filters,
     * optionally restricted to sessions updated within strict bounds.
     */
    public SessionPage list(
        Principal principal,
        Integer requestedLimit,
        String cursor,
        String requestedTitle,
        Instant updatedAfter,
        Instant updatedBefore
    ) {
        Objects.requireNonNull(principal, "principal");
        int limit = requestedLimit == null ? DEFAULT_PAGE_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_PAGE_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_PAGE_LIMIT);
        }
        SessionCursor after = cursor == null ? null : SessionCursor.decode(cursor);
        String titleContains = null;
        if (requestedTitle != null) {
            String title = requestedTitle.strip();
            if (title.isEmpty() || title.length() > 100) {
                throw PlatformException.invalid(
                    "title filter must be between 1 and 100 characters");
            }
            titleContains = title.toLowerCase(Locale.ROOT);
        }
        List<AgentSession> found = sessions.listOwned(
            principal.tenantId(),
            principal.workspaceId(),
            principal.externalUserId(),
            principal.agentId(),
            after == null ? null : after.updatedAt(),
            after == null ? null : after.sessionId(),
            limit + 1,
            titleContains,
            updatedAfter,
            updatedBefore
        );
        boolean hasMore = found.size() > limit;
        List<AgentSession> page = hasMore ? found.subList(0, limit) : found;
        String nextCursor = hasMore ? SessionCursor.encode(page.get(page.size() - 1)) : null;
        return new SessionPage(page, nextCursor);
    }
}
