package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.AuditStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditFilter;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.ToolCallAuditSummary;
import com.agentx.platform.core.audit.ToolCallAuditToolSummary;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.RunEventTypes;
import com.agentx.platform.protocol.ToolCallAuditSummaryView;
import com.agentx.platform.protocol.ToolCallAuditToolSummaryView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminAuditSummaryControllerTest {

    private static final String ADMIN_KEY =
        "{{SECRET_xsr0bk5g}}-admin-audit-summary-controller-test-key";

    @Test
    void returnsGlobalAuditCountsAndRejectsMissingKeyOrWindow() {
        AtomicReference<ToolCallAuditFilter> captured = new AtomicReference<>();
        AuditStore store = new AuditStore() {
            @Override
            public List<ToolCallAudit> findToolCalls(
                String tenantId,
                String workspaceId,
                String agentId,
                ToolCallAuditFilter filter,
                com.agentx.platform.core.audit.ToolCallAuditCursor after,
                int limit
            ) {
                throw new AssertionError("admin summary must use the global read");
            }

            @Override
            public ToolCallAuditSummary summarizeAllToolCalls(ToolCallAuditFilter filter) {
                captured.set(filter);
                return new ToolCallAuditSummary(
                    3,
                    1,
                    1,
                    1,
                    List.of(new ToolCallAuditToolSummary("lookup_customer", 3, 1, 1, 1)));
            }
        };
        AdminAuditSummaryController controller = new AdminAuditSummaryController(
            new AdminKeyVerifier(ADMIN_KEY),
            new ToolCallAuditService(store));
        Instant from = Instant.parse("2026-12-26T10:00:00Z");
        Instant to = Instant.parse("2026-12-26T11:00:00Z");

        ToolCallAuditSummaryView view = controller.summary(
            ADMIN_KEY,
            "run_1",
            "alice",
            "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED,
            from.toString(),
            to.toString());

        assertEquals(3, view.totalEvents());
        assertEquals(1, view.startedEvents());
        assertEquals(1, view.completedEvents());
        assertEquals(1, view.failedEvents());
        assertEquals(List.of(new ToolCallAuditToolSummaryView("lookup_customer", 3, 1, 1, 1)),
            view.tools());
        assertEquals(new ToolCallAuditFilter(
            "run_1", "alice", "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED, from, to), captured.get());

        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> controller.summary(ADMIN_KEY, null, null, null, null, null, null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.summary(null, null, null, null, null,
                    from.toString(), to.toString())).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.summary(ADMIN_KEY + "-wrong", null, null, null, null,
                    from.toString(), to.toString())).code());
    }
}
