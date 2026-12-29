package com.agentx.platform.server.console;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.auth.SigningKey;
import com.agentx.platform.core.console.InMemoryConsoleSessionStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.server.config.ConsoleProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleSessionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-28T11:00:00Z");

    @Test
    void adminSessionExpiresAndCsrfAndOriginAreEnforced() {
        MutableClock clock = new MutableClock(NOW);
        ConsoleProperties properties = properties();
        ConsoleSessionService service = new ConsoleSessionService(
            properties, clock, tokenService(clock));
        ConsoleSessionService.AdminSession session =
            service.loginAdmin("pilot-admin", "console-admin-password-2026");
        assertNotNull(session.csrfToken());
        HttpServletRequest plain = request(
            new Cookie(ConsoleSessionService.ADMIN_COOKIE, session.id()), null);

        assertEquals(session.username(),
            service.requireAdmin(plain, null, false).username());
        PlatformException badCsrf = assertThrows(PlatformException.class,
            () -> service.requireAdmin(plain, "wrong", true));
        assertEquals(PlatformException.Code.FORBIDDEN, badCsrf.code());
        assertEquals(session.username(),
            service.requireAdmin(plain, session.csrfToken(), true).username());

        HttpServletRequest crossSite = request(
            new Cookie(ConsoleSessionService.ADMIN_COOKIE, session.id()),
            "http://evil.example");
        PlatformException crossSiteError = assertThrows(PlatformException.class,
            () -> service.requireAdmin(crossSite, session.csrfToken(), true));
        assertEquals(PlatformException.Code.FORBIDDEN, crossSiteError.code());

        clock.advance(Duration.ofMinutes(31));
        PlatformException expired = assertThrows(PlatformException.class,
            () -> service.requireAdmin(plain, null, false));
        assertEquals(PlatformException.Code.UNAUTHENTICATED, expired.code());
        assertEquals("Console session expired", expired.getMessage());
        PlatformException replayed = assertThrows(PlatformException.class,
            () -> service.requireAdmin(plain, null, false));
        assertEquals("Console authentication required", replayed.getMessage());
    }

    @Test
    void approverAndAdminSessionsAreSeparate() {
        MutableClock clock = new MutableClock(NOW);
        ConsoleSessionService service = new ConsoleSessionService(
            properties(), clock, tokenService(clock));
        ConsoleSessionService.AdminSession admin =
            service.loginAdmin("pilot-admin", "console-admin-password-2026");
        ConsoleSessionService.ApproverSession approver =
            service.loginApprover("pilot-approver", "console-approver-password-2026");

        HttpServletRequest adminRequest = request(
            new Cookie(ConsoleSessionService.ADMIN_COOKIE, admin.id()), null);
        HttpServletRequest approverRequest = request(
            new Cookie(ConsoleSessionService.APPROVER_COOKIE, approver.id()), null);
        assertEquals(PlatformException.Code.UNAUTHENTICATED, assertThrows(
            PlatformException.class,
            () -> service.requireApprover(adminRequest, admin.csrfToken(), false)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED, assertThrows(
            PlatformException.class,
            () -> service.requireAdmin(approverRequest, approver.csrfToken(), false)).code());
        assertThrows(PlatformException.class,
            () -> service.loginApprover("pilot-approver", "wrong-password-123"));
        assertThrows(PlatformException.class,
            () -> service.loginAdmin("pilot-admin", "wrong-password-123"));

        ConsoleSessionService.IssuedDebugToken adminDebug =
            service.issueDebugToken(admin, "agent-a");
        assertEquals("console-debug:pilot-admin", adminDebug.externalUserId());
        EmbedTokenService tokens = tokenService(clock);
        assertNotNull(tokens.verify(adminDebug.token()));
        ConsoleSessionService.IssuedDebugToken approverToken =
            service.issueApproverToken(approver);
        assertEquals(List.of("approver"), tokens.verify(approverToken.token()).roles()
            .stream().toList());
    }

    @Test
    void disabledConsoleRejectsEveryRoute() {
        MutableClock clock = new MutableClock(NOW);
        ConsoleProperties properties = properties();
        properties.setEnabled(false);
        ConsoleSessionService service = new ConsoleSessionService(
            properties, clock, tokenService(clock));
        PlatformException error = assertThrows(PlatformException.class,
            () -> service.loginAdmin("pilot-admin", "console-admin-password-2026"));
        assertEquals(PlatformException.Code.NOT_FOUND, error.code());
        assertEquals(PlatformException.Code.NOT_FOUND, assertThrows(
            PlatformException.class,
            () -> service.requireAdmin(request(null, null), null, false)).code());
    }

    @Test
    void approverTokenTtlIsConfigurableAndValidated() {
        MutableClock clock = new MutableClock(NOW);
        ConsoleProperties properties = properties();
        properties.setApproverTokenTtlSeconds(120);
        ConsoleSessionService service = new ConsoleSessionService(
            properties, clock, tokenService(clock));
        ConsoleSessionService.ApproverSession approver =
            service.loginApprover("pilot-approver", "console-approver-password-2026");
        ConsoleSessionService.IssuedDebugToken issued = service.issueApproverToken(approver);
        assertEquals(NOW.plusSeconds(120), issued.expiresAt());

        ConsoleProperties tooShort = properties();
        tooShort.setApproverTokenTtlSeconds(10);
        assertThrows(IllegalArgumentException.class,
            () -> new ConsoleSessionService(tooShort, clock, tokenService(clock)));

        ConsoleProperties tooLong = properties();
        tooLong.setApproverTokenTtlSeconds(3601);
        assertThrows(IllegalArgumentException.class,
            () -> new ConsoleSessionService(tooLong, clock, tokenService(clock)));
    }

    @Test
    void loginFailuresAreRateLimitedAndResetAfterSuccessOrWindow() {
        MutableClock clock = new MutableClock(NOW);
        ConsoleSessionService service = new ConsoleSessionService(
            properties(), clock, tokenService(clock));

        for (int i = 0; i < 5; i++) {
            PlatformException failed = assertThrows(PlatformException.class,
                () -> service.loginAdmin("pilot-admin", "wrong-password-123"));
            assertEquals(PlatformException.Code.UNAUTHENTICATED, failed.code());
        }
        PlatformException limited = assertThrows(PlatformException.class,
            () -> service.loginAdmin("pilot-admin", "console-admin-password-2026"));
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, limited.code());

        clock.advance(Duration.ofMinutes(5));
        ConsoleSessionService.AdminSession session =
            service.loginAdmin("pilot-admin", "console-admin-password-2026");
        assertNotNull(session.id());

        for (int i = 0; i < 4; i++) {
            assertThrows(PlatformException.class,
                () -> service.loginApprover("pilot-approver", "wrong-password-123"));
        }
        assertNotNull(service.loginApprover("pilot-approver", "console-approver-password-2026"));
        for (int i = 0; i < 5; i++) {
            assertEquals(PlatformException.Code.UNAUTHENTICATED, assertThrows(
                PlatformException.class,
                () -> service.loginApprover("pilot-approver", "wrong-password-123")).code());
        }
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, assertThrows(
            PlatformException.class,
            () -> service.loginApprover("pilot-approver", "wrong-password-123")).code());
    }

    @Test
    void startupRejectsApproversWhenRoleCatalogExcludesApprover() {
        MutableClock clock = new MutableClock(NOW);
        ConsoleProperties properties = properties();
        RoleCatalog withoutApprover = new RoleCatalog(List.of("auditor"));
        assertThrows(IllegalArgumentException.class,
            () -> new ConsoleSessionService(
                properties, clock, tokenService(clock), withoutApprover));

        RoleCatalog withApprover = new RoleCatalog(List.of("approver", "auditor"));
        assertNotNull(new ConsoleSessionService(
            properties, clock, tokenService(clock), withApprover));
    }

    @Test
    void sessionStorePersistsSha256HashInsteadOfRawCookieValue() {
        MutableClock clock = new MutableClock(NOW);
        ConsoleProperties properties = properties();
        InMemoryConsoleSessionStore store = new InMemoryConsoleSessionStore();
        ConsoleSessionService service = new ConsoleSessionService(
            properties, clock, tokenService(clock),
            store, new LocalConsoleAuthProvider(properties),
            (RoleCatalog) null, null);

        ConsoleSessionService.AdminSession admin =
            service.loginAdmin("pilot-admin", "console-admin-password-2026");
        String adminHash = ConsoleSessionService.sessionStorageId(admin.id());
        assertTrue(adminHash.startsWith("sha256:"));
        assertTrue(store.findById(admin.id()).isEmpty());
        assertTrue(store.findById(adminHash).isPresent());
        HttpServletRequest adminReq = request(
            new Cookie(ConsoleSessionService.ADMIN_COOKIE, admin.id()), null);
        assertEquals(admin.username(), service.requireAdmin(adminReq, null, false).username());
        service.logoutAdmin(adminReq, admin.csrfToken());
        assertTrue(store.findById(adminHash).isEmpty());

        ConsoleSessionService.ApproverSession approver =
            service.loginApprover("pilot-approver", "console-approver-password-2026");
        String approverHash = ConsoleSessionService.sessionStorageId(approver.id());
        assertTrue(approverHash.startsWith("sha256:"));
        assertTrue(store.findById(approver.id()).isEmpty());
        assertTrue(store.findById(approverHash).isPresent());
        HttpServletRequest approverReq = request(
            new Cookie(ConsoleSessionService.APPROVER_COOKIE, approver.id()), null);
        assertEquals(approver.username(),
            service.requireApprover(approverReq, null, false).username());
        service.logoutApprover(approverReq, approver.csrfToken());
        assertTrue(store.findById(approverHash).isEmpty());
    }

    private static ConsoleProperties properties() {
        ConsoleProperties properties = new ConsoleProperties();
        properties.setEnabled(true);
        ConsoleProperties.PilotAdmin admin = new ConsoleProperties.PilotAdmin();
        admin.setUsername("pilot-admin");
        admin.setPassword("console-admin-password-2026");
        admin.setTenantId("tenant-console");
        admin.setWorkspaceId("workspace-console");
        properties.setAdmin(admin);
        ConsoleProperties.PilotApprover approver = new ConsoleProperties.PilotApprover();
        approver.setUsername("pilot-approver");
        approver.setPassword("console-approver-password-2026");
        approver.setTenantId("tenant-console");
        approver.setWorkspaceId("workspace-console");
        approver.setAgentId("agent-a");
        approver.setExternalUserId("approver-1");
        properties.setApprovers(new java.util.ArrayList<>(List.of(approver)));
        return properties;
    }

    private static EmbedTokenService tokenService(Clock clock) {
        return new EmbedTokenService(
            new SigningKey("k1", "console-unit-test-signing-secret-0123456789"),
            List.of(), clock);
    }

    private static HttpServletRequest request(Cookie cookie, String origin) {
        Cookie[] cookies = cookie == null ? null : new Cookie[]{cookie};
        return (HttpServletRequest) Proxy.newProxyInstance(
            ConsoleSessionServiceTest.class.getClassLoader(),
            new Class<?>[]{HttpServletRequest.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "getCookies" -> cookies;
                case "getHeader" -> "Origin".equals(arguments[0]) ? origin : null;
                case "getScheme" -> "http";
                case "getServerName" -> "127.0.0.1";
                case "getServerPort" -> 8080;
                case "isSecure" -> false;
                case "toString" -> "ConsoleTestRequest";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == arguments[0];
                default -> defaultValue(method.getReturnType());
            });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        return 0;
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        MutableClock(Instant current) {
            this.current = current;
        }

        void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
