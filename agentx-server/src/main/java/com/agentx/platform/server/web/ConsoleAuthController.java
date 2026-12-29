package com.agentx.platform.server.web;

import com.agentx.platform.protocol.ConsoleApproverSessionView;
import com.agentx.platform.protocol.ConsoleEmbedTokenView;
import com.agentx.platform.protocol.ConsoleLoginRequest;
import com.agentx.platform.protocol.ConsoleSessionView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import com.agentx.platform.server.console.ConsoleSessionService.ApproverSession;
import com.agentx.platform.server.console.ConsoleSessionService.IssuedDebugToken;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Same-origin pilot console session routes. The platform admin key is never
 * accepted here; credentials are validated by the server against deployment
 * configuration and exchanged for an opaque HttpOnly session cookie plus a
 * per-session CSRF token.
 */
@RestController
@RequestMapping("/console/api")
public class ConsoleAuthController {

    private final ConsoleSessionService sessions;

    public ConsoleAuthController(ConsoleSessionService sessions) {
        this.sessions = sessions;
    }

    @PostMapping("/auth/login")
    public ResponseEntity<ConsoleSessionView> login(
        @RequestBody ConsoleLoginRequest request,
        HttpServletRequest httpRequest,
        HttpServletResponse httpResponse
    ) {
        sessions.requireSameOrigin(httpRequest);
        AdminSession session = sessions.loginAdmin(
            request.username(), request.password());
        httpResponse.addHeader(HttpHeaders.SET_COOKIE,
            ConsoleControllerSupport.cookie(
                ConsoleSessionService.ADMIN_COOKIE,
                session.id(),
                sessions.adminSessionTtl(),
                sessions.cookieSecure(httpRequest)).toString());
        return ResponseEntity.ok(adminView(session));
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest httpRequest,
        HttpServletResponse httpResponse
    ) {
        sessions.logoutAdmin(httpRequest, csrf);
        httpResponse.addHeader(HttpHeaders.SET_COOKIE,
            ConsoleControllerSupport.clearCookie(
                ConsoleSessionService.ADMIN_COOKIE,
                sessions.cookieSecure(httpRequest)).toString());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/auth/session")
    public ConsoleSessionView session(HttpServletRequest httpRequest) {
        return adminView(sessions.requireAdmin(httpRequest, null, false));
    }

    @PostMapping("/auth/approver/login")
    public ResponseEntity<ConsoleApproverSessionView> approverLogin(
        @RequestBody ConsoleLoginRequest request,
        HttpServletRequest httpRequest,
        HttpServletResponse httpResponse
    ) {
        sessions.requireSameOrigin(httpRequest);
        ApproverSession session = sessions.loginApprover(
            request.username(), request.password());
        httpResponse.addHeader(HttpHeaders.SET_COOKIE,
            ConsoleControllerSupport.cookie(
                ConsoleSessionService.APPROVER_COOKIE,
                session.id(),
                sessions.adminSessionTtl(),
                sessions.cookieSecure(httpRequest)).toString());
        return ResponseEntity.ok(approverView(session));
    }

    @PostMapping("/auth/approver/logout")
    public ResponseEntity<Void> approverLogout(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest httpRequest,
        HttpServletResponse httpResponse
    ) {
        sessions.logoutApprover(httpRequest, csrf);
        httpResponse.addHeader(HttpHeaders.SET_COOKIE,
            ConsoleControllerSupport.clearCookie(
                ConsoleSessionService.APPROVER_COOKIE,
                sessions.cookieSecure(httpRequest)).toString());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/auth/approver/session")
    public ConsoleApproverSessionView approverSession(HttpServletRequest httpRequest) {
        return approverView(sessions.requireApprover(httpRequest, null, false));
    }

    @PostMapping("/approvals/token")
    public ConsoleEmbedTokenView approvalToken(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest httpRequest
    ) {
        ApproverSession session = sessions.requireApprover(httpRequest, csrf, true);
        IssuedDebugToken issued = sessions.issueApproverToken(session);
        return new ConsoleEmbedTokenView(
            issued.token(), issued.expiresAt(), issued.externalUserId());
    }

    private ConsoleSessionView adminView(AdminSession session) {
        return new ConsoleSessionView(
            session.username(),
            session.tenantId(),
            session.workspaceId(),
            session.csrfToken(),
            session.expiresAt(),
            sessions.approvalEntryAvailable(),
            session.roles().stream().sorted().toList()
        );
    }

    private static ConsoleApproverSessionView approverView(ApproverSession session) {
        return new ConsoleApproverSessionView(
            session.username(),
            session.tenantId(),
            session.workspaceId(),
            session.agentId(),
            session.externalUserId(),
            session.csrfToken(),
            session.expiresAt()
        );
    }
}
