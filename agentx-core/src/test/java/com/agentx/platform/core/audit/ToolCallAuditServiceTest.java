package com.agentx.platform.core.audit;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ToolCallAuditServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00Z");

    @Test
    void requiresTheAuditorRole() {
        ToolCallAuditService service = new ToolCallAuditService((t, w, a, l) -> List.of());
        Principal ordinary = new Principal(
            "tenant-a", "workspace-1", "alice", "agent-1", "embed", NOW.plusSeconds(60));

        PlatformException error = assertThrows(PlatformException.class,
            () -> service.list(ordinary, null));

        assertEquals(PlatformException.Code.FORBIDDEN, error.code());
    }

    @Test
    void usesTheTokenScopeDefaultLimitAndValidatesTheRequestedLimit() {
        List<String> calls = new ArrayList<>();
        List<Integer> limits = new ArrayList<>();
        ToolCallAudit entry = new ToolCallAudit(
            "run_1", "alice", "call_1", "lookup_customer",
            "tool.call.started", 7, NOW);
        AuditStore store = (tenant, workspace, agent, limit) -> {
            calls.add(tenant + "|" + workspace + "|" + agent);
            limits.add(limit);
            return List.of(entry);
        };
        ToolCallAuditService service = new ToolCallAuditService(store);
        Principal auditor = new Principal(
            "tenant-a", "workspace-1", "auditor-1", "agent-1", "embed",
            NOW.plusSeconds(60), Set.of("auditor"));

        assertEquals(List.of(entry), service.list(auditor, null));
        assertEquals(100, limits.get(0));
        assertEquals("tenant-a|workspace-1|agent-1", calls.get(0));
        service.list(auditor, 25);
        assertEquals(25, limits.get(1));
        PlatformException low = assertThrows(PlatformException.class,
            () -> service.list(auditor, 0));
        assertEquals(PlatformException.Code.INVALID_REQUEST, low.code());
        PlatformException high = assertThrows(PlatformException.class,
            () -> service.list(auditor, 501));
        assertEquals(PlatformException.Code.INVALID_REQUEST, high.code());
    }
}
