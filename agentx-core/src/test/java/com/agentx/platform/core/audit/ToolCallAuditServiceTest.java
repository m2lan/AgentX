package com.agentx.platform.core.audit;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.RunEventTypes;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ToolCallAuditServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00Z");
    private static final Principal AUDITOR = new Principal(
        "tenant-a", "workspace-1", "auditor-1", "agent-1", "embed",
        NOW.plusSeconds(60), Set.of("auditor"));
    private static final Principal ORDINARY = new Principal(
        "tenant-a", "workspace-1", "alice", "agent-1", "embed",
        NOW.plusSeconds(60));

    @Test
    void requiresTheAuditorRole() {
        ToolCallAuditService service = new ToolCallAuditService(
            (tenant, workspace, agent, filter, after, limit) -> List.of());

        PlatformException error = assertThrows(PlatformException.class,
            () -> service.page(ORDINARY, ToolCallAuditQuery.firstPage(null)));

        assertEquals(PlatformException.Code.FORBIDDEN, error.code());
        PlatformException exportError = assertThrows(PlatformException.class,
            () -> service.export(ORDINARY, ToolCallAuditQuery.firstPage(null), null));
        assertEquals(PlatformException.Code.FORBIDDEN, exportError.code());
    }

    @Test
    void passesTheTokenScopeAndNarrowingFiltersToTheStore() {
        AtomicReference<String> scope = new AtomicReference<>();
        AtomicReference<ToolCallAuditFilter> filter = new AtomicReference<>();
        int[] requestedLimit = new int[1];
        ToolCallAudit entry = new ToolCallAudit(
            "run_1", "alice", "call_1", "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED, 7, NOW);
        AuditStore store = (tenant, workspace, agent, narrowed, after, limit) -> {
            scope.set(tenant + "|" + workspace + "|" + agent);
            filter.set(narrowed);
            requestedLimit[0] = limit;
            return List.of(entry);
        };
        ToolCallAuditService service = new ToolCallAuditService(store);
        Instant from = NOW.minusSeconds(60);
        Instant to = NOW.plusSeconds(60);

        ToolCallAuditPage page = service.page(AUDITOR, new ToolCallAuditQuery(
            "run_1", "alice", "lookup_customer", RunEventTypes.TOOL_CALL_STARTED,
            from, to, null, 25));

        assertEquals("tenant-a|workspace-1|agent-1", scope.get());
        assertEquals(new ToolCallAuditFilter(
            "run_1", "alice", "lookup_customer", RunEventTypes.TOOL_CALL_STARTED, from, to),
            filter.get());
        assertEquals(26, requestedLimit[0], "service must probe for one extra row");
        assertEquals(List.of(entry), page.items());
        assertNull(page.nextCursor());
    }

    @Test
    void returnsACursorForTheLastReturnedRowAndResumesStrictlyAfterIt() {
        ToolCallAudit newest = new ToolCallAudit(
            "run_1", "alice", "call_1", "lookup_customer",
            RunEventTypes.TOOL_CALL_COMPLETED, 9, NOW.plusSeconds(2));
        ToolCallAudit boundary = new ToolCallAudit(
            "run_1", "alice", "call_2", "lookup_customer",
            RunEventTypes.TOOL_CALL_FAILED, 8, NOW.plusSeconds(1));
        ToolCallAudit notReturned = new ToolCallAudit(
            "run_2", "alice", "call_3", "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED, 10, NOW);
        AuditStore firstPage = (tenant, workspace, agent, filter, after, limit) -> {
            assertEquals(3, limit);
            assertNull(after);
            return List.of(newest, boundary, notReturned);
        };
        ToolCallAuditService service = new ToolCallAuditService(firstPage);

        ToolCallAuditPage page = service.page(AUDITOR, ToolCallAuditQuery.firstPage(2));

        assertEquals(List.of(newest, boundary), page.items());
        assertNotNull(page.nextCursor());
        ToolCallAuditCursor cursor = ToolCallAuditCursor.decode(page.nextCursor());
        assertEquals(boundary.occurredAt(), cursor.occurredAt());
        assertEquals(boundary.sequence(), cursor.sequence());
        assertEquals(boundary.runId(), cursor.runId());

        AtomicReference<ToolCallAuditCursor> resumedAfter = new AtomicReference<>();
        ToolCallAuditService resumed = new ToolCallAuditService(
            (tenant, workspace, agent, filter, after, limit) -> {
                resumedAfter.set(after);
                return List.of(notReturned);
            });
        ToolCallAuditPage last = resumed.page(AUDITOR, new ToolCallAuditQuery(
            null, null, null, null, null, null, page.nextCursor(), 2));

        assertEquals(cursor, resumedAfter.get());
        assertEquals(List.of(notReturned), last.items());
        assertNull(last.nextCursor());
    }

    @Test
    void appliesTheDefaultLimitAndValidatesQueryValues() {
        int[] requestedLimit = new int[1];
        ToolCallAuditService service = new ToolCallAuditService(
            (tenant, workspace, agent, filter, after, limit) -> {
                requestedLimit[0] = limit;
                return List.of();
            });

        service.list(AUDITOR, null);
        assertEquals(101, requestedLimit[0]);
        service.list(AUDITOR, 500);
        assertEquals(501, requestedLimit[0]);

        for (int invalid : new int[]{0, 501}) {
            PlatformException error = assertThrows(PlatformException.class,
                () -> service.list(AUDITOR, invalid));
            assertEquals(PlatformException.Code.INVALID_REQUEST, error.code());
        }
        for (String invalid : new String[]{
            "message.delta", "run.completed", "TOOL.CALL.STARTED", ""}) {
            PlatformException error = assertThrows(PlatformException.class,
                () -> service.page(AUDITOR, new ToolCallAuditQuery(
                    null, null, null, invalid, null, null, null, null)));
            assertEquals(PlatformException.Code.INVALID_REQUEST, error.code());
        }
        for (String eventType : List.of(
            RunEventTypes.TOOL_CALL_STARTED,
            RunEventTypes.TOOL_CALL_COMPLETED,
            RunEventTypes.TOOL_CALL_FAILED)) {
            service.page(AUDITOR, new ToolCallAuditQuery(
                null, null, null, eventType, null, null, null, null));
        }

        List<ToolCallAuditQuery> invalidFilters = List.of(
            query(" ", null, null, null, null),
            query("run_" + "x".repeat(77), null, null, null, null),
            query(null, " ", null, null, null),
            query(null, "u".repeat(129), null, null, null),
            query(null, null, " ", null, null),
            query(null, null, "t".repeat(129), null, null),
            query(null, null, null, NOW, NOW.minusSeconds(1)),
            query(null, null, null, Instant.MAX, null)
        );
        for (ToolCallAuditQuery invalid : invalidFilters) {
            PlatformException error = assertThrows(PlatformException.class,
                () -> service.page(AUDITOR, invalid));
            assertEquals(PlatformException.Code.INVALID_REQUEST, error.code());
        }
        assertThrows(PlatformException.class, () -> service.page(
            AUDITOR, new ToolCallAuditQuery(
                null, null, null, null, null, null, "not-a-cursor", null)));
        // Equal bounds are a valid empty time interval.
        service.page(AUDITOR, query(null, null, null, NOW, NOW));
    }

    @Test
    void cursorRoundTripsAndRejectsMalformedTokens() {
        ToolCallAuditCursor cursor = new ToolCallAuditCursor(NOW, 12, "run_abc");

        assertEquals(cursor, ToolCallAuditCursor.decode(cursor.encode()));
        assertThrows(IllegalArgumentException.class, () -> ToolCallAuditCursor.decode("%%%"));
        assertThrows(IllegalArgumentException.class, () -> ToolCallAuditCursor.decode(""));
        assertThrows(IllegalArgumentException.class, () -> new ToolCallAuditCursor(NOW, 0, "run_abc"));
        assertThrows(IllegalArgumentException.class, () -> new ToolCallAuditCursor(NOW, 1, " "));
    }

    @Test
    void exportIsBoundedByMaxRowsAndReturnsAContinuationCursor() {
        ToolCallAudit newest = new ToolCallAudit(
            "run_1", "alice", "call_1", "lookup_customer",
            RunEventTypes.TOOL_CALL_COMPLETED, 3, NOW.plusSeconds(2));
        ToolCallAudit boundary = new ToolCallAudit(
            "run_1", "alice", "call_2", "lookup_customer",
            RunEventTypes.TOOL_CALL_STARTED, 2, NOW.plusSeconds(1));
        ToolCallAudit remaining = new ToolCallAudit(
            "run_1", "alice", "call_3", "lookup_customer",
            RunEventTypes.TOOL_CALL_FAILED, 1, NOW);
        int[] requested = new int[1];
        ToolCallAuditService withMore = new ToolCallAuditService(
            (tenant, workspace, agent, filter, after, limit) -> {
                requested[0] = limit;
                return List.of(newest, boundary, remaining);
            });

        ToolCallAuditPage export = withMore.export(
            AUDITOR, ToolCallAuditQuery.firstPage(1), 2);

        assertEquals(3, requested[0], "export asks for maxRows + 1");
        assertEquals(List.of(newest, boundary), export.items());
        ToolCallAuditCursor cursor = ToolCallAuditCursor.decode(export.nextCursor());
        assertEquals(boundary.occurredAt(), cursor.occurredAt());
        assertEquals(boundary.sequence(), cursor.sequence());
        assertEquals(boundary.runId(), cursor.runId());

        // The normal page limit is ignored by export; maxRows bounds it.
        withMore.export(AUDITOR, ToolCallAuditQuery.firstPage(1), null);
        assertEquals(1001, requested[0]);
        withMore.export(AUDITOR, ToolCallAuditQuery.firstPage(null), 5000);
        assertEquals(5001, requested[0]);
        for (int invalid : new int[]{0, 5001}) {
            PlatformException error = assertThrows(PlatformException.class,
                () -> withMore.export(AUDITOR, ToolCallAuditQuery.firstPage(null), invalid));
            assertEquals(PlatformException.Code.INVALID_REQUEST, error.code());
        }

        ToolCallAuditService exactlyFits = new ToolCallAuditService(
            (tenant, workspace, agent, filter, after, limit) -> {
                assertEquals(3, limit);
                return List.of(newest, boundary);
            });
        ToolCallAuditPage last = exactlyFits.export(
            AUDITOR, ToolCallAuditQuery.firstPage(null), 2);
        assertEquals(List.of(newest, boundary), last.items());
        assertNull(last.nextCursor());
    }

    private static ToolCallAuditQuery query(
        String runId,
        String externalUserId,
        String toolName,
        Instant from,
        Instant to
    ) {
        return new ToolCallAuditQuery(
            runId, externalUserId, toolName, null, from, to, null, null);
    }
}
