package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.core.session.SessionPage;
import com.agentx.platform.protocol.CreateSessionRequest;
import com.agentx.platform.protocol.RenameSessionRequest;
import com.agentx.platform.protocol.SessionView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;

@RestController
@RequestMapping("/v1/sessions")
public class SessionController {

    public static final String NEXT_CURSOR_HEADER = "X-AgentX-Session-Next-Cursor";

    private final RequestAuthentication authentication;
    private final SessionService sessions;

    public SessionController(RequestAuthentication authentication, SessionService sessions) {
        this.authentication = authentication;
        this.sessions = sessions;
    }

    @PostMapping
    public SessionView create(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestBody(required = false) CreateSessionRequest request
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        AgentSession session = sessions.create(
            principal,
            request == null ? null : request.title(),
            request == null ? null : request.context()
        );
        return ApiViews.session(session);
    }

    @GetMapping("/{sessionId}")
    public SessionView get(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String sessionId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return ApiViews.session(sessions.requireOwned(principal, sessionId));
    }

    @PostMapping("/{sessionId}/rename")
    public SessionView rename(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String sessionId,
        @RequestBody(required = false) RenameSessionRequest request
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return ApiViews.session(sessions.rename(
            principal,
            sessionId,
            request == null ? null : request.title()
        ));
    }

    @GetMapping
    public ResponseEntity<List<SessionView>> list(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        @RequestParam(name = "title", required = false) String title,
        @RequestParam(name = "updatedAfter", required = false) String updatedAfter,
        @RequestParam(name = "updatedBefore", required = false) String updatedBefore
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        SessionPage page = sessions.list(
            principal, limit, cursor, title,
            updatedAfter == null ? null : parseInstant(updatedAfter, "updatedAfter"),
            updatedBefore == null ? null : parseInstant(updatedBefore, "updatedBefore"));
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream().map(ApiViews::session).toList());
    }

    private static Instant parseInstant(String value, String field) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException exception) {
            throw PlatformException.invalid(
                field + " must be an ISO-8601 timestamp with offset");
        }
    }
}
