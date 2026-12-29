package com.agentx.platform.server.console;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.console.AdminAuditActions;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.core.console.ConsoleLoginRateLimiter;
import com.agentx.platform.core.console.ConsoleRoles;
import com.agentx.platform.core.console.ConsoleSession;
import com.agentx.platform.core.console.ConsoleSessionKind;
import com.agentx.platform.core.console.ConsoleSessionStore;
import com.agentx.platform.core.console.InMemoryConsoleLoginRateLimiter;
import com.agentx.platform.core.console.InMemoryConsoleSessionStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.server.config.ConsoleProperties;
import com.agentx.platform.server.config.OidcConsoleProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Console session and authorization service. Sessions are persisted through
 * {@link ConsoleSessionStore} (shared across instances); credentials are
 * authenticated through {@link ConsoleAuthProvider}; and successful
 * login/logout is written to the append-only admin audit.
 */
@Component
public class ConsoleSessionService {

    public static final String ADMIN_COOKIE = "AGENTX_CONSOLE_SESSION";
    public static final String APPROVER_COOKIE = "AGENTX_CONSOLE_APPROVER_SESSION";
    public static final String CSRF_HEADER = "X-AgentX-CSRF-Token";

    private static final Pattern SIMPLE_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$");
    private static final Pattern USERNAME =
        Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._@+~-]{0,63}$");
    private static final int MAX_SESSIONS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final ConsoleProperties properties;
    private final Clock clock;
    private final EmbedTokenService tokenService;
    private final RoleCatalog roleCatalog;
    private final ConsoleSessionStore sessions;
    private final ConsoleAuthProvider authProvider;
    private final AdminAuditService audit;
    private final ConsoleLoginRateLimiter loginLimiter;
    private final boolean localAdminLoginEnabled;

    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService
    ) {
        this(properties, clock, tokenService, (RoleCatalog) null);
    }

    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService,
        RoleCatalog roleCatalog
    ) {
        this(
            properties,
            clock,
            tokenService,
            new InMemoryConsoleSessionStore(),
            new LocalConsoleAuthProvider(properties),
            roleCatalog,
            null
        );
    }

    @Autowired
    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService,
        ConsoleSessionStore sessions,
        ConsoleAuthProvider authProvider,
        ObjectProvider<RoleCatalog> roleCatalogProvider,
        ObjectProvider<AdminAuditService> auditProvider,
        ConsoleLoginRateLimiter loginLimiter,
        ObjectProvider<OidcConsoleProperties> oidcProperties
    ) {
        this(
            properties,
            clock,
            tokenService,
            sessions,
            authProvider,
            roleCatalogProvider == null ? null : roleCatalogProvider.getIfAvailable(),
            auditProvider == null ? null : auditProvider.getIfAvailable(),
            loginLimiter,
            oidcProperties == null
                || oidcProperties.getIfAvailable() == null
                || oidcProperties.getIfAvailable().localAdminLoginEnabled()
        );
    }

    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService,
        ConsoleSessionStore sessions,
        ConsoleAuthProvider authProvider,
        RoleCatalog roleCatalog,
        AdminAuditService audit
    ) {
        this(properties, clock, tokenService, sessions, authProvider, roleCatalog, audit,
            new InMemoryConsoleLoginRateLimiter());
    }

    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService,
        ConsoleSessionStore sessions,
        ConsoleAuthProvider authProvider,
        RoleCatalog roleCatalog,
        AdminAuditService audit,
        ConsoleLoginRateLimiter loginLimiter
    ) {
        this(properties, clock, tokenService, sessions, authProvider,
            roleCatalog, audit, loginLimiter, true);
    }

    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService,
        ConsoleSessionStore sessions,
        ConsoleAuthProvider authProvider,
        RoleCatalog roleCatalog,
        AdminAuditService audit,
        ConsoleLoginRateLimiter loginLimiter,
        boolean localAdminLoginEnabled
    ) {
        this.properties = properties;
        this.clock = clock;
        this.tokenService = tokenService;
        this.roleCatalog = roleCatalog;
        this.sessions = sessions;
        this.authProvider = authProvider;
        this.audit = audit;
        this.loginLimiter = loginLimiter == null
            ? new InMemoryConsoleLoginRateLimiter() : loginLimiter;
        this.localAdminLoginEnabled = localAdminLoginEnabled;
        normalizeApprovers();
        validateConfiguration();
    }

    public boolean enabled() {
        return properties.isEnabled();
    }

    /** False only in explicit OIDC-exclusive mode. */
    public boolean localAdminLoginEnabled() {
        return localAdminLoginEnabled;
    }

    public boolean approvalEntryAvailable() {
        return properties.isEnabled() && !properties.getApprovers().isEmpty();
    }

    public Duration adminSessionTtl() {
        return Duration.ofMinutes(properties.getSessionTtlMinutes());
    }

    public AdminSession loginAdmin(String username, String password) {
        requireEnabled();
        if (!localAdminLoginEnabled) {
            throw PlatformException.notFound("Local console login is disabled");
        }
        Instant now = clock.instant();
        purgeExpired(now);
        if (!loginLimiter.tryRecordAttempt("admin", username, now)) {
            throw PlatformException.tooManyRequests(
                "Too many failed login attempts; retry later");
        }
        ConsoleIdentity identity = authProvider.authenticateAdmin(username, password)
            .orElse(null);
        if (identity == null) {
            throw PlatformException.unauthenticated("Invalid console credentials");
        }
        loginLimiter.clear("admin", username);
        return establishAdminSession(identity);
    }

    /**
     * Establishes the same V16 persisted administrator session after an
     * external (OIDC) identity has been fully verified by the server. Roles
     * are re-validated against the configured console and role catalogs.
     */
    public AdminSession loginVerifiedAdmin(ConsoleIdentity identity) {
        requireEnabled();
        return establishAdminSession(identity);
    }

    private AdminSession establishAdminSession(ConsoleIdentity identity) {
        if (identity == null || identity.kind() != ConsoleSessionKind.ADMIN) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN,
                "Only administrator identities may open a console session");
        }
        Set<String> roles = identity.roles();
        if (roles.isEmpty()
            || roles.stream().anyMatch(role ->
                !ConsoleRoles.CONFIGURABLE_ADMIN_ROLES.contains(role))
            || (roleCatalog != null && roles.stream().anyMatch(role -> !roleCatalog.allows(role)))) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN,
                "The console role is not allowed to perform this action");
        }
        Instant now = clock.instant();
        purgeExpired(now);
        if (sessions.countActive(ConsoleSessionKind.ADMIN, now) >= MAX_SESSIONS) {
            throw PlatformException.tooManyRequests(
                "Too many active console sessions; retry later");
        }
        String cookieToken = randomToken();
        String storageId = sessionStorageId(cookieToken);
        String csrf = randomToken();
        ConsoleSession stored = new ConsoleSession(
            storageId, ConsoleSessionKind.ADMIN, identity.username(),
            identity.tenantId(), identity.workspaceId(), "", "",
            identity.roles(), csrf, now, now.plus(adminSessionTtl()));
        sessions.create(stored);
        recordAudit(identity.username(), identity.tenantId(), identity.workspaceId(),
            identity.roles(), AdminAuditActions.LOGIN, "console_session",
            identity.username(), "success");
        return adminView(cookieToken, stored);
    }

    public AdminSession requireAdmin(
        HttpServletRequest request,
        String csrfHeader,
        boolean write
    ) {
        return requireAdminRole(request, csrfHeader, write, ConsoleRoles.ADMIN_READERS);
    }

    public AdminSession requireAgentWrite(
        HttpServletRequest request,
        String csrfHeader,
        boolean write
    ) {
        return requireAdminRole(request, csrfHeader, write, ConsoleRoles.AGENT_WRITERS);
    }

    public AdminSession requirePolicyWrite(
        HttpServletRequest request,
        String csrfHeader,
        boolean write
    ) {
        return requireAdminRole(request, csrfHeader, write, ConsoleRoles.POLICY_WRITERS);
    }

    public AdminSession requireAuditRead(
        HttpServletRequest request,
        String csrfHeader,
        boolean write
    ) {
        return requireAdminRole(request, csrfHeader, write, ConsoleRoles.AUDIT_READERS);
    }

    private AdminSession requireAdminRole(
        HttpServletRequest request,
        String csrfHeader,
        boolean write,
        Set<String> allowedRoles
    ) {
        requireEnabled();
        if (write) {
            requireSameOrigin(request);
        }
        String cookieValue = cookie(request, ADMIN_COOKIE);
        String storageId = cookieValue == null ? null : sessionStorageId(cookieValue);
        ConsoleSession stored = storageId == null ? null : sessions.findById(storageId)
            .filter(session -> session.kind() == ConsoleSessionKind.ADMIN)
            .orElse(null);
        AdminSession session = stored == null ? null : adminView(storageId, stored);
        if (session == null) {
            throw PlatformException.unauthenticated("Console authentication required");
        }
        if (!session.expiresAt().isAfter(clock.instant())) {
            sessions.delete(storageId);
            throw PlatformException.unauthenticated("Console session expired");
        }
        if (!session.roles().stream().anyMatch(allowedRoles::contains)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN,
                "The console role is not allowed to perform this action");
        }
        if (write) {
            requireCsrf(csrfHeader, session.csrfToken());
        }
        return session;
    }

    public void logoutAdmin(HttpServletRequest request, String csrfHeader) {
        AdminSession session = requireAdmin(request, csrfHeader, true);
        sessions.delete(session.id());
        recordAudit(session.username(), session.tenantId(), session.workspaceId(),
            session.roles(), AdminAuditActions.LOGOUT, "console_session",
            session.username(), "success");
    }

    public ApproverSession loginApprover(String username, String password) {
        requireEnabled();
        Instant now = clock.instant();
        purgeExpired(now);
        if (!loginLimiter.tryRecordAttempt("approver", username, now)) {
            throw PlatformException.tooManyRequests(
                "Too many failed login attempts; retry later");
        }
        ConsoleIdentity identity = authProvider.authenticateApprover(username, password)
            .orElse(null);
        if (identity == null) {
            throw PlatformException.unauthenticated("Invalid approver credentials");
        }
        loginLimiter.clear("approver", username);
        if (sessions.countActive(ConsoleSessionKind.APPROVER, now) >= MAX_SESSIONS) {
            throw PlatformException.tooManyRequests(
                "Too many active console sessions; retry later");
        }
        String cookieToken = randomToken();
        String storageId = sessionStorageId(cookieToken);
        String csrf = randomToken();
        ConsoleSession stored = new ConsoleSession(
            storageId, ConsoleSessionKind.APPROVER, identity.username(),
            identity.tenantId(), identity.workspaceId(), identity.agentId(),
            identity.externalUserId(), identity.roles(), csrf, now,
            now.plus(adminSessionTtl()));
        sessions.create(stored);
        recordAudit(identity.username(), identity.tenantId(), identity.workspaceId(),
            identity.roles(), AdminAuditActions.LOGIN, "console_session",
            identity.username(), "success");
        return approverView(cookieToken, stored);
    }

    public ApproverSession requireApprover(
        HttpServletRequest request,
        String csrfHeader,
        boolean write
    ) {
        requireEnabled();
        if (write) {
            requireSameOrigin(request);
        }
        String cookieValue = cookie(request, APPROVER_COOKIE);
        String storageId = cookieValue == null ? null : sessionStorageId(cookieValue);
        ConsoleSession stored = storageId == null ? null : sessions.findById(storageId)
            .filter(session -> session.kind() == ConsoleSessionKind.APPROVER)
            .orElse(null);
        ApproverSession session = stored == null ? null : approverView(storageId, stored);
        if (session == null) {
            throw PlatformException.unauthenticated("Approver authentication required");
        }
        if (!session.expiresAt().isAfter(clock.instant())) {
            sessions.delete(storageId);
            throw PlatformException.unauthenticated("Approver session expired");
        }
        if (write) {
            requireCsrf(csrfHeader, session.csrfToken());
        }
        return session;
    }

    public void logoutApprover(HttpServletRequest request, String csrfHeader) {
        ApproverSession session = requireApprover(request, csrfHeader, true);
        sessions.delete(session.id());
        recordAudit(session.username(), session.tenantId(), session.workspaceId(),
            Set.of(ConsoleRoles.APPROVER), AdminAuditActions.LOGOUT,
            "console_session", session.username(), "success");
    }

    public IssuedDebugToken issueDebugToken(AdminSession session, String agentId) {
        requireEnabled();
        String externalUserId = "console-debug:" + session.username();
        EmbedTokenService.IssuedToken token = tokenService.issue(
            session.tenantId(),
            session.workspaceId(),
            externalUserId,
            agentId,
            properties.getDebugTokenTtlSeconds(),
            List.of()
        );
        return new IssuedDebugToken(token.value(), token.expiresAt(), externalUserId);
    }

    public IssuedDebugToken issueApproverToken(ApproverSession session) {
        requireEnabled();
        EmbedTokenService.IssuedToken token = tokenService.issue(
            session.tenantId(),
            session.workspaceId(),
            session.externalUserId(),
            session.agentId(),
            properties.getApproverTokenTtlSeconds(),
            List.of("approver")
        );
        return new IssuedDebugToken(
            token.value(), token.expiresAt(), session.externalUserId());
    }

    public void requireSameOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            return;
        }
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
            || ("https".equalsIgnoreCase(scheme) && port == 443);
        String expected = scheme + "://" + host + (defaultPort ? "" : ":" + port);
        if (!origin.equalsIgnoreCase(expected)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN, "Cross-site console request rejected");
        }
    }

    public boolean cookieSecure(HttpServletRequest request) {
        return properties.isCookieSecure() || request.isSecure();
    }

    private void requireCsrf(String header, String expected) {
        if (header == null || !constantTimeEquals(header, expected)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN, "Invalid CSRF token");
        }
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw PlatformException.notFound("Console is disabled");
        }
    }

    private void purgeExpired(Instant now) {
        sessions.deleteExpired(now);
        loginLimiter.deleteExpired(now);
    }

    private void normalizeApprovers() {
        java.util.List<ConsoleProperties.PilotApprover> configured = new java.util.ArrayList<>();
        for (ConsoleProperties.PilotApprover approver : properties.getApprovers()) {
            if (approver == null) {
                throw new IllegalArgumentException("agentx.console.approvers entry must not be null");
            }
            approver.setUsername(trim(approver.getUsername()));
            approver.setTenantId(trim(approver.getTenantId()));
            approver.setWorkspaceId(trim(approver.getWorkspaceId()));
            approver.setAgentId(trim(approver.getAgentId()));
            approver.setExternalUserId(trim(approver.getExternalUserId()));
            if (approver.getUsername().isEmpty()
                && approver.getPassword().isEmpty()
                && approver.getTenantId().isEmpty()
                && approver.getWorkspaceId().isEmpty()
                && approver.getAgentId().isEmpty()
                && approver.getExternalUserId().isEmpty()) {
                continue;
            }
            configured.add(approver);
        }
        properties.setApprovers(configured);
    }

    private void validateConfiguration() {
        if (!properties.isEnabled()) {
            return;
        }
        List<ConsoleProperties.PilotAdmin> admins = ConfiguredConsoleAdmins.all(properties);
        if (admins.isEmpty() && localAdminLoginEnabled) {
            throw new IllegalArgumentException(
                "agentx.console.admins must contain at least one administrator");
        }
        Set<String> names = new java.util.HashSet<>();
        Set<String> debugIdentities = new java.util.HashSet<>();
        for (ConsoleProperties.PilotAdmin admin : admins) {
            if (admin == null) {
                throw new IllegalArgumentException("agentx.console.admins entry must not be null");
            }
            admin.setUsername(trim(admin.getUsername()));
            admin.setTenantId(trim(admin.getTenantId()));
            admin.setWorkspaceId(trim(admin.getWorkspaceId()));
            if (!USERNAME.matcher(admin.getUsername()).matches()) {
                throw new IllegalArgumentException(
                    "agentx.console.admins usernames must be valid");
            }
            if (admin.getPassword() == null || admin.getPassword().length() < 12) {
                throw new IllegalArgumentException(
                    "agentx.console.admin credential must be at least 12 characters when console is enabled");
            }
            if (!SIMPLE_ID.matcher(admin.getTenantId()).matches()
                || !SIMPLE_ID.matcher(admin.getWorkspaceId()).matches()) {
                throw new IllegalArgumentException(
                    "agentx.console.admin tenantId/workspaceId must be valid identifiers");
            }
            Set<String> roles = ConfiguredConsoleAdmins.roles(properties, admin);
            if (roles.isEmpty()
                || roles.stream().anyMatch(role ->
                    !ConsoleRoles.CONFIGURABLE_ADMIN_ROLES.contains(role))) {
                throw new IllegalArgumentException(
                    "agentx.console.admins roles must be non-empty and use platform_admin/workspace_admin/approver/auditor");
            }
            if (!names.add(admin.getUsername())) {
                throw new IllegalArgumentException(
                    "agentx.console.admins usernames must be unique");
            }
            debugIdentities.add(admin.getTenantId() + "|" + admin.getWorkspaceId()
                + "|console-debug:" + admin.getUsername());
        }
        if (properties.getSessionTtlMinutes() < 1 || properties.getSessionTtlMinutes() > 480) {
            throw new IllegalArgumentException(
                "agentx.console.session-ttl-minutes must be between 1 and 480");
        }
        if (properties.getDebugTokenTtlSeconds() < 30
            || properties.getDebugTokenTtlSeconds() > 3600) {
            throw new IllegalArgumentException(
                "agentx.console.debug-token-ttl-seconds must be between 30 and 3600");
        }
        if (properties.getApproverTokenTtlSeconds() < 30
            || properties.getApproverTokenTtlSeconds() > 3600) {
            throw new IllegalArgumentException(
                "agentx.console.approver-token-ttl-seconds must be between 30 and 3600");
        }
        if (!properties.getApprovers().isEmpty()
            && roleCatalog != null
            && !roleCatalog.allows("approver")) {
            throw new IllegalArgumentException(
                "agentx.security.allowed-roles must include 'approver' when console approvers are configured");
        }
        java.util.Set<String> approverNames = new java.util.HashSet<>();
        for (ConsoleProperties.PilotApprover approver : properties.getApprovers()) {
            if (!USERNAME.matcher(approver.getUsername()).matches()
                || approver.getPassword() == null || approver.getPassword().length() < 12
                || !SIMPLE_ID.matcher(approver.getTenantId()).matches()
                || !SIMPLE_ID.matcher(approver.getWorkspaceId()).matches()
                || !SIMPLE_ID.matcher(approver.getAgentId()).matches()
                || !SIMPLE_ID.matcher(approver.getExternalUserId()).matches()) {
                throw new IllegalArgumentException(
                    "agentx.console.approvers entries require valid username/credential(12+)/tenant/workspace/agent/externalUserId");
            }
            if (debugIdentities.contains(approver.getTenantId() + "|"
                + approver.getWorkspaceId() + "|" + approver.getExternalUserId())) {
                throw new IllegalArgumentException(
                    "A pilot approver must be independent from every console debug identity");
            }
            if (!approverNames.add(approver.getUsername())) {
                throw new IllegalArgumentException(
                    "agentx.console.approvers usernames must be unique");
            }
        }
    }

    static String sessionStorageId(String cookieToken) {
        return "sha256:" + HexFormat.of().formatHex(digest(cookieToken));
    }

    private AdminSession adminView(String id, ConsoleSession session) {
        return new AdminSession(
            id, session.username(), session.tenantId(),
            session.workspaceId(), session.csrfToken(), session.expiresAt(),
            session.roles());
    }

    private ApproverSession approverView(String id, ConsoleSession session) {
        return new ApproverSession(
            id, session.username(), session.tenantId(),
            session.workspaceId(), session.agentId(), session.externalUserId(),
            session.csrfToken(), session.expiresAt());
    }

    private void recordAudit(
        String username,
        String tenantId,
        String workspaceId,
        Set<String> roles,
        String action,
        String targetType,
        String targetId,
        String result
    ) {
        if (audit == null) {
            return;
        }
        audit.record(username, tenantId, workspaceId, roles,
            action, targetType, targetId, result);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    private static boolean constantTimeEquals(String left, String right) {
        return java.security.MessageDigest.isEqual(digest(left), digest(right));
    }

    private static byte[] digest(String value) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public record AdminSession(
        String id,
        String username,
        String tenantId,
        String workspaceId,
        String csrfToken,
        Instant expiresAt,
        Set<String> roles
    ) {
    }

    public record ApproverSession(
        String id,
        String username,
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId,
        String csrfToken,
        Instant expiresAt
    ) {
    }

    public record IssuedDebugToken(String token, Instant expiresAt, String externalUserId) {
    }
}
