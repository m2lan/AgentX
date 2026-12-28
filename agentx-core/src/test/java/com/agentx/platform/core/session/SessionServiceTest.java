package com.agentx.platform.core.session;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-23T04:00:00Z"), ZoneOffset.UTC);
    private final SessionService service = new SessionService(new InMemorySessionRepository(), clock);

    @Test
    void sessionIsCreatedForPrincipalAndContainsNoCrossTenantAuthority() {
        Principal alice = principal("tenant-a", "workspace-1", "alice");

        AgentSession session = service.create(alice, "  Customer follow-up  ", Map.of("page", "customer:42"));

        assertNotNull(session.sessionId());
        assertEquals("tenant-a", session.tenantId());
        assertEquals("Customer follow-up", session.title());
        assertEquals("customer:42", session.context().get("page"));
        assertEquals("alice", service.requireOwned(alice, session.sessionId()).externalUserId());
        AgentSession renamed = service.rename(alice, session.sessionId(), "  Updated title  ");
        assertEquals("Updated title", renamed.title());
        assertEquals(session.context(), renamed.context());
        assertEquals(session.createdAt(), renamed.createdAt());
        assertEquals("Updated title", service.requireOwned(alice, session.sessionId()).title());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.rename(alice, session.sessionId(), "   ")).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.rename(alice, session.sessionId(), "x".repeat(201))).code());
        assertEquals(PlatformException.Code.NOT_FOUND,
            assertThrows(PlatformException.class,
                () -> service.rename(principal("tenant-a", "workspace-1", "bob"),
                    session.sessionId(), "hijack")).code());
    }

    @Test
    void anotherUserInSameTenantCannotReadSession() {
        AgentSession session = service.create(principal("tenant-a", "workspace-1", "alice"), null, null);
        Principal bob = principal("tenant-a", "workspace-1", "bob");

        PlatformException error = assertThrows(PlatformException.class,
            () -> service.requireOwned(bob, session.sessionId()));

        assertEquals(PlatformException.Code.NOT_FOUND, error.code());
    }

    @Test
    void anotherWorkspaceOrAgentCannotReadSession() {
        AgentSession session = service.create(principal("tenant-a", "workspace-1", "alice"), null, null);

        assertThrows(PlatformException.class, () ->
            service.requireOwned(principal("tenant-a", "workspace-2", "alice"), session.sessionId()));
        assertThrows(PlatformException.class, () ->
            service.requireOwned(principalWithAgent("tenant-a", "workspace-1", "alice", "agent-2"), session.sessionId()));
    }

    @Test
    void missingSessionUsesTheSameNotFoundResult() {
        PlatformException error = assertThrows(PlatformException.class,
            () -> service.requireOwned(principal("tenant-a", "workspace-1", "alice"), "sess_missing"));
        assertEquals(PlatformException.Code.NOT_FOUND, error.code());
    }

    @Test
    void listUsesOwnerScopeAndKeysetPagination() {
        SessionRepository repository = new InMemorySessionRepository();
        SessionService service = new SessionService(repository, clock);
        Instant base = Instant.parse("2026-12-23T03:00:00Z");
        addSession(repository, "sess_a", "alice", "agent-1", base, "Report Alpha");
        addSession(repository, "sess_b", "alice", "agent-1", base.plusSeconds(1), "report beta");
        addSession(repository, "sess_c", "alice", "agent-1", base.plusSeconds(2), "Other gamma");
        addSession(repository, "sess_d", "bob", "agent-1", base.plusSeconds(3), "Report bob");
        addSession(repository, "sess_e", "alice", "agent-2", base.plusSeconds(4), "Report agent");

        Principal alice = principal("tenant-a", "workspace-1", "alice");
        SessionPage first = service.list(alice, 2, null);
        assertEquals(List.of("sess_c", "sess_b"),
            first.items().stream().map(AgentSession::sessionId).toList());
        assertNotNull(first.nextCursor());
        SessionPage second = service.list(alice, 2, first.nextCursor());
        assertEquals(List.of("sess_a"),
            second.items().stream().map(AgentSession::sessionId).toList());
        assertNull(second.nextCursor());

        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class, () -> service.list(alice, 0, null)).code());
        assertThrows(PlatformException.class, () -> service.list(alice, 2, "not-a-cursor"));

        SessionPage titledFirst = service.list(alice, 1, null, " report ");
        assertEquals(List.of("sess_b"),
            titledFirst.items().stream().map(AgentSession::sessionId).toList());
        assertNotNull(titledFirst.nextCursor());
        SessionPage titledSecond = service.list(alice, 1, titledFirst.nextCursor(), "REPORT");
        assertEquals(List.of("sess_a"),
            titledSecond.items().stream().map(AgentSession::sessionId).toList());
        assertNull(titledSecond.nextCursor());
        assertTrue(service.list(alice, 10, null, "%").items().isEmpty());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.list(alice, 10, null, "   ")).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.list(alice, 10, null, "x".repeat(101))).code());
        SessionPage recent = service.list(
            alice, 10, null, null, base.plusSeconds(1));
        assertEquals(List.of("sess_c"),
            recent.items().stream().map(AgentSession::sessionId).toList());
        assertTrue(service.list(
            alice, 10, null, "report", base.plusSeconds(1)).items().isEmpty());
        SessionPage recentTitled = service.list(
            alice, 10, null, "REPORT", base.plusMillis(500));
        assertEquals(List.of("sess_b"),
            recentTitled.items().stream().map(AgentSession::sessionId).toList());
        SessionPage older = service.list(
            alice, 10, null, null, null, base.plusSeconds(1));
        assertEquals(List.of("sess_a"),
            older.items().stream().map(AgentSession::sessionId).toList());
        SessionPage olderReport = service.list(
            alice, 10, null, "REPORT", null, base.plusSeconds(2));
        assertEquals(List.of("sess_b", "sess_a"),
            olderReport.items().stream().map(AgentSession::sessionId).toList());

        AgentSession renamed = service.rename(alice, "sess_a", "  Renamed  ");
        assertEquals("Renamed", renamed.title());
        assertEquals(clock.instant(), renamed.updatedAt());
        SessionPage afterRename = service.list(alice, 2, null);
        assertEquals(List.of("sess_a", "sess_c"),
            afterRename.items().stream().map(AgentSession::sessionId).toList());
    }

    private static void addSession(
        SessionRepository repository, String id, String user, String agent, Instant updatedAt
    ) {
        addSession(repository, id, user, agent, updatedAt, "title");
    }

    private static void addSession(
        SessionRepository repository,
        String id,
        String user,
        String agent,
        Instant updatedAt,
        String title
    ) {
        repository.create(new AgentSession(
            id, "tenant-a", "workspace-1", user, agent,
            title, Map.of(), updatedAt, updatedAt));
    }

    private static Principal principal(String tenant, String workspace, String user) {
        return new Principal(tenant, workspace, user, "agent-1", "embed",
            Instant.parse("2026-12-23T05:00:00Z"));
    }

    private static Principal principalWithAgent(String tenant, String workspace, String user, String agent) {
        return new Principal(tenant, workspace, user, agent, "embed",
            Instant.parse("2026-12-23T05:00:00Z"));
    }
}
