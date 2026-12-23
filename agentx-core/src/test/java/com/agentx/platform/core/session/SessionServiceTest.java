package com.agentx.platform.core.session;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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

    private static Principal principal(String tenant, String workspace, String user) {
        return new Principal(tenant, workspace, user, "agent-1", "embed",
            Instant.parse("2026-12-23T05:00:00Z"));
    }

    private static Principal principalWithAgent(String tenant, String workspace, String user, String agent) {
        return new Principal(tenant, workspace, user, agent, "embed",
            Instant.parse("2026-12-23T05:00:00Z"));
    }
}
