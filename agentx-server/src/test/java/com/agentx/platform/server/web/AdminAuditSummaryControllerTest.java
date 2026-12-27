package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.AuditStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditCursor;
import com.agentx.platform.core.audit.ToolCallAuditFilter;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.ToolCallAuditSummary;
import com.agentx.platform.core.audit.ToolCallAuditToolSummary;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.RunEventTypes;
import com.agentx.platform.protocol.ToolCallAuditView;
import com.agentx.platform.protocol.ToolCallAuditSummaryView;
import com.agentx.platform.protocol.ToolCallAuditToolSummaryView;
import com.agentx.platform.protocol.ToolCallAuditTimelineView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminAuditSummaryControllerTest {

    private static final String ADMIN_KEY =
        "{{SECRET_xsr0bk5g}}-admin-audit-summary-controller-test-key";

    @Test
    void returnsGlobalAuditCountsAndRejectsMissingKeyOrWindow() {
        AtomicReference<ToolCallAuditFilter> captured = new AtomicReference<>();
        AtomicReference<ToolCallAuditFilter> listFilter = new AtomicReference<>();
        AtomicReference<ToolCallAuditCursor> listAfter = new AtomicReference<>();
        AtomicReference<Integer> listLimit = new AtomicReference<>();
        Instant from = Instant.parse("2026-12-26T10:00:00Z");
        Instant to = Instant.parse("2026-12-26T11:00:00Z");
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

            @Override
            public List<ToolCallAudit> findToolCallsAll(
                ToolCallAuditFilter filter,
                ToolCallAuditCursor after,
                int limit
            ) {
                listFilter.set(filter);
                listAfter.set(after);
                listLimit.set(limit);
                return List.of(
                    new ToolCallAudit(
                        "run_1", "alice", "call_1", "lookup_customer",
                        RunEventTypes.TOOL_CALL_STARTED, 3, to.minusSeconds(3)),
                    new ToolCallAudit(
                        "run_1", "alice", "call_2", "lookup_customer",
                        RunEventTypes.TOOL_CALL_COMPLETED, 2, to.minusSeconds(2)),
                    new ToolCallAudit(
                        "run_1", "alice", "call_3", "lookup_customer",
                        RunEventTypes.TOOL_CALL_FAILED, 1, to.minusSeconds(1)));
            }
        };
        AdminAuditSummaryController controller = new AdminAuditSummaryController(
            new AdminKeyVerifier(ADMIN_KEY),
            new ToolCallAuditService(store),
            new ObjectMapper());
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

        ResponseEntity<List<ToolCallAuditView>> page = controller.toolCalls(
            ADMIN_KEY,
            2,
            "run_1",
            "alice",
            "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED,
            from.toString(),
            to.toString(),
            null);
        assertEquals(200, page.getStatusCode().value());
        assertEquals(2, page.getBody().size());
        assertEquals("call_1", page.getBody().get(0).toolCallId());
        assertNotNull(page.getHeaders().getFirst(AuditController.NEXT_CURSOR_HEADER));
        assertEquals(new ToolCallAuditFilter(
            "run_1", "alice", "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED, from, to), listFilter.get());
        assertNull(listAfter.get());
        assertEquals(3, listLimit.get());

        ResponseEntity<byte[]> csv = controller.exportToolCalls(
            ADMIN_KEY,
            2,
            "csv",
            "run_1",
            "alice",
            "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED,
            from.toString(),
            to.toString(),
            null);
        assertEquals(200, csv.getStatusCode().value());
        assertNotNull(csv.getHeaders().getContentType());
        assertEquals("attachment; filename=\"agentx-tool-call-audit.csv\"",
            csv.getHeaders().getFirst("Content-Disposition"));
        assertEquals("no-store", csv.getHeaders().getCacheControl());
        assertEquals("nosniff", csv.getHeaders().getFirst("X-Content-Type-Options"));
        assertNotNull(csv.getHeaders().getFirst(AuditController.NEXT_CURSOR_HEADER));
        String[] csvLines = new String(csv.getBody(), StandardCharsets.UTF_8).split("\r\n");
        assertEquals(3, csvLines.length);
        assertEquals(
            "runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt",
            csvLines[0]);
        assertEquals("call_1", csvLines[1].split(",")[2]);
        assertEquals("call_2", csvLines[2].split(",")[2]);
        assertEquals(3, listLimit.get());

        ToolCallAuditTimelineView timeline = controller.timeline(
            ADMIN_KEY,
            "hour",
            "run_1",
            "alice",
            "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED,
            from.toString(),
            to.toString()
        );
        assertEquals(from, timeline.from());
        assertEquals(to, timeline.to());
        assertEquals("hour", timeline.bucket());
        assertEquals(1, timeline.buckets().size());
        assertEquals(from, timeline.buckets().get(0).bucketStart());
        assertEquals(3, timeline.buckets().get(0).summary().totalEvents());
        assertEquals(1, timeline.buckets().get(0).summary().startedEvents());
        assertEquals(1, timeline.buckets().get(0).summary().completedEvents());
        assertEquals(1, timeline.buckets().get(0).summary().failedEvents());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> controller.timeline(ADMIN_KEY, "minute",
                    null, null, null, null, from.toString(), to.toString())).code());

        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> controller.summary(ADMIN_KEY, null, null, null, null, null, null)).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> controller.toolCalls(ADMIN_KEY, 0, null, null, null, null,
                    null, null, null)).code());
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
