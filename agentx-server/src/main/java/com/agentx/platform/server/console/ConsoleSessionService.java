package com.agentx.platform.server.console;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.server.config.ConsoleProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * In-memory pilot console sessions. Only the server resolves the session
 * identity; the browser receives an opaque HttpOnly cookie plus a per-session
 * CSRF token. Platform administrators and approvers use separate cookies and
 * separate session maps, so an administrator never gains approval rights.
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
    private static final int MAX_LOGIN_FAILURES = 5;
    private static final int MAX_FAILURE_TRACKERS = 1024;
    private static final Duration LOGIN_FAILURE_WINDOW = Duration.ofMinutes(5);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final ConsoleProperties properties;
    private final Clock clock;
    private final EmbedTokenService tokenService;
    private final RoleCatalog roleCatalog;
    private final Map<String, AdminSession> admins = new ConcurrentHashMap<>();
    private final Map<String, ApproverSession> approvers = new ConcurrentHashMap<>();
    private final Map<String, LoginFailure> loginFailures = new ConcurrentHashMap<>();

    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService
    ) {
        this(properties, clock, tokenService, (RoleCatalog) null);
    }

    @Autowired
    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService,
        ObjectProvider<RoleCatalog> roleCatalogProvider
    ) {
        this(
            properties,
            clock,
            tokenService,
            roleCatalogProvider == null ? null : roleCatalogProvider.getIfAvailable()
        );
    }

    public ConsoleSessionService(
        ConsoleProperties properties,
        Clock clock,
        EmbedTokenService tokenService,
        RoleCatalog roleCatalog
    ) {
        this.properties = properties;
        this.clock = clock;
        this.tokenService = tokenService;
        this.roleCatalog = roleCatalog;
        normalizeApprovers();
        validateConfiguration();
    }

    public boolean enabled() {
        return properties.isEnabled();
    }

    public boolean approvalEntryAvailable() {
        return properties.isEnabled() && !properties.getApprovers().isEmpty();
    }

    public Duration adminSessionTtl() {
        return Duration.ofMinutes(properties.getSessionTtlMinutes());
    }

    public AdminSession loginAdmin(String username, String password) {
        requireEnabled();
        Instant now = clock.instant();
        purgeExpired(now);
        String failureKey = "admin:" + normalizeFailureKey(username);
        checkLoginNotRateLimited(failureKey, now);
        ConsoleProperties.PilotAdmin admin = properties.getAdmin();
        boolean usernameMatches = constantTimeEquals(
            username == null ? "" : username, admin.getUsername() == null ? "" : admin.getUsername());
        boolean passwordMatches = constantTimeEquals(
            password == null ? "" : password,
            admin.getPassword() == null ? "" : admin.getPassword());
        if (!usernameMatches || !passwordMatches) {
            recordLoginFailure(failureKey, now);
            throw PlatformException.unauthenticated("Invalid console credentials");
        }
        loginFailures.remove(failureKey);
        if (admins.size() >= MAX_SESSIONS) {
            throw PlatformException.tooManyRequests(
                "Too many active console sessions; retry later");
        }
        String id = randomToken();
        String csrf = randomToken();
        AdminSession session = new AdminSession(
            id,
            admin.getUsername(),
            admin.getTenantId(),
            admin.getWorkspaceId(),
            csrf,
            now.plus(adminSessionTtl())
        );
        admins.put(id, session);
        return session;
    }

    public AdminSession requireAdmin(
        HttpServletRequest request,
        String csrfHeader,
        boolean write
    ) {
        requireEnabled();
        if (write) {
            requireSameOrigin(request);
        }
        String cookieValue = cookie(request, ADMIN_COOKIE);
        AdminSession session = cookieValue == null ? null : admins.get(cookieValue);
        if (session == null) {
            throw PlatformException.unauthenticated("Console authentication required");
        }
        if (!session.expiresAt().isAfter(clock.instant())) {
            admins.remove(cookieValue);
            throw PlatformException.unauthenticated("Console session expired");
        }
        if (write) {
            requireCsrf(csrfHeader, session.csrfToken());
        }
        return session;
    }

    public void logoutAdmin(HttpServletRequest request, String csrfHeader) {
        AdminSession session = requireAdmin(request, csrfHeader, true);
        admins.remove(session.id());
    }

    public ApproverSession loginApprover(String username, String password) {
        requireEnabled();
        Instant now = clock.instant();
        purgeExpired(now);
        String failureKey = "approver:" + normalizeFailureKey(username);
        checkLoginNotRateLimited(failureKey, now);
        ConsoleProperties.PilotApprover matched = null;
        for (ConsoleProperties.PilotApprover candidate : properties.getApprovers()) {
            boolean usernameMatches = constantTimeEquals(
                username == null ? "" : username,
                candidate.getUsername() == null ? "" : candidate.getUsername());
            boolean passwordMatches = constantTimeEquals(
                password == null ? "" : password,
                candidate.getPassword() == null ? "" : candidate.getPassword());
            if (usernameMatches && passwordMatches) {
                matched = candidate;
            }
        }
        if (matched == null) {
            recordLoginFailure(failureKey, now);
            throw PlatformException.unauthenticated("Invalid approver credentials");
        }
        loginFailures.remove(failureKey);
        if (approvers.size() >= MAX_SESSIONS) {
            throw PlatformException.tooManyRequests(
                "Too many active console sessions; retry later");
        }
        String id = randomToken();
        String csrf = randomToken();
        ApproverSession session = new ApproverSession(
            id,
            matched.getUsername(),
            matched.getTenantId(),
            matched.getWorkspaceId(),
            matched.getAgentId(),
            matched.getExternalUserId(),
            csrf,
            now.plus(adminSessionTtl())
        );
        approvers.put(id, session);
        return session;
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
        ApproverSession session = cookieValue == null ? null : approvers.get(cookieValue);
        if (session == null) {
            throw PlatformException.unauthenticated("Approver authentication required");
        }
        if (!session.expiresAt().isAfter(clock.instant())) {
            approvers.remove(cookieValue);
            throw PlatformException.unauthenticated("Approver session expired");
        }
        if (write) {
            requireCsrf(csrfHeader, session.csrfToken());
        }
        return session;
    }

    public void logoutApprover(HttpServletRequest request, String csrfHeader) {
        ApproverSession session = requireApprover(request, csrfHeader, true);
        approvers.remove(session.id());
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
        admins.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        approvers.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        loginFailures.entrySet().removeIf(entry ->
            !entry.getValue().windowStart().plus(LOGIN_FAILURE_WINDOW).isAfter(now));
    }

    private void checkLoginNotRateLimited(String failureKey, Instant now) {
        LoginFailure failure = loginFailures.get(failureKey);
        if (failure != null
            && failure.windowStart().plus(LOGIN_FAILURE_WINDOW).isAfter(now)
            && failure.count() >= MAX_LOGIN_FAILURES) {
            throw PlatformException.tooManyRequests(
                "Too many failed login attempts; retry later");
        }
    }

    private void recordLoginFailure(String failureKey, Instant now) {
        if (!loginFailures.containsKey(failureKey) && loginFailures.size() >= MAX_FAILURE_TRACKERS) {
            loginFailures.entrySet().stream()
                .min(Comparator.comparing(entry -> entry.getValue().windowStart()))
                .map(Map.Entry::getKey)
                .ifPresent(loginFailures::remove);
        }
        loginFailures.compute(failureKey, (key, existing) -> {
            if (existing == null
                || !existing.windowStart().plus(LOGIN_FAILURE_WINDOW).isAfter(now)) {
                return new LoginFailure(now, 1);
            }
            return new LoginFailure(existing.windowStart(), existing.count() + 1);
        });
    }

    private static String normalizeFailureKey(String username) {
        String value = trim(username).toLowerCase(Locale.ROOT);
        if (value.length() > 64) {
            return value.substring(0, 64);
        }
        return value;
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
                // Optional env-backed approver placeholder is simply not configured.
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
        ConsoleProperties.PilotAdmin admin = properties.getAdmin();
        if (admin == null || !USERNAME.matcher(trim(admin.getUsername())).matches()) {
            throw new IllegalArgumentException(
                "agentx.console.admin.username must be a valid pilot administrator name");
        }
        if (admin.getPassword() == null || admin.getPassword().length() < 12) {
            throw new IllegalArgumentException(
                "agentx.console.admin.password must be at least 12 characters when console is enabled");
        }
        if (!SIMPLE_ID.matcher(trim(admin.getTenantId())).matches()
            || !SIMPLE_ID.matcher(trim(admin.getWorkspaceId())).matches()) {
            throw new IllegalArgumentException(
                "agentx.console.admin tenantId/workspaceId must be valid identifiers");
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
        java.util.Set<String> names = new java.util.HashSet<>();
        for (ConsoleProperties.PilotApprover approver : properties.getApprovers()) {
            if (!USERNAME.matcher(approver.getUsername()).matches()
                || approver.getPassword() == null || approver.getPassword().length() < 12
                || !SIMPLE_ID.matcher(approver.getTenantId()).matches()
                || !SIMPLE_ID.matcher(approver.getWorkspaceId()).matches()
                || !SIMPLE_ID.matcher(approver.getAgentId()).matches()
                || !SIMPLE_ID.matcher(approver.getExternalUserId()).matches()) {
                throw new IllegalArgumentException(
                    "agentx.console.approvers entries require valid username/password(12+)/tenant/workspace/agent/externalUserId");
            }
            if (approver.getTenantId().equals(admin.getTenantId())
                && approver.getWorkspaceId().equals(admin.getWorkspaceId())
                && approver.getExternalUserId().equals(
                    "console-debug:" + admin.getUsername())) {
                throw new IllegalArgumentException(
                    "A pilot approver must be independent from the console debug identity");
            }
            if (!names.add(approver.getUsername())) {
                throw new IllegalArgumentException(
                    "agentx.console.approvers usernames must be unique");
            }
        }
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
        return MessageDigest.isEqual(digest(left), digest(right));
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public record AdminSession(
        String id,
        String username,
        String tenantId,
        String workspaceId,
        String csrfToken,
        Instant expiresAt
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

    private record LoginFailure(Instant windowStart, int count) {
    }
}
