package com.agentx.platform.core.audit;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.RunEventTypes;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void summaryRequiresAuditorRoleAndARequiredBoundedTimeWindow() {
        AtomicInteger reads = new AtomicInteger();
        ToolCallAuditService service = new ToolCallAuditService(
            (tenant, workspace, agent, filter, after, limit) -> {
                reads.incrementAndGet();
                return List.of();
            });
        Instant from = NOW.minus(Duration.ofDays(31));
        Instant to = NOW;

        PlatformException denied = assertThrows(PlatformException.class,
            () -> service.summary(ORDINARY, new ToolCallAuditSummaryQuery(
                null, null, null, null, from, to)));
        assertEquals(PlatformException.Code.FORBIDDEN, denied.code());

        for (ToolCallAuditSummaryQuery invalid : List.of(
            new ToolCallAuditSummaryQuery(null, null, null, null, null, to),
            new ToolCallAuditSummaryQuery(null, null, null, null, from, null),
            new ToolCallAuditSummaryQuery(null, null, null, null, NOW, NOW.minusSeconds(1)),
            new ToolCallAuditSummaryQuery(
                null, null, null, null, NOW.minus(Duration.ofDays(31)).minusMillis(1), NOW),
            new ToolCallAuditSummaryQuery(null, null, null, "message.delta", from, to),
            new ToolCallAuditSummaryQuery(" ", null, null, null, from, to)
        )) {
            PlatformException error = assertThrows(PlatformException.class,
                () -> service.summary(AUDITOR, invalid));
            assertEquals(PlatformException.Code.INVALID_REQUEST, error.code());
        }
        assertEquals(0, reads.get(), "invalid summary queries must not read the store");

        ToolCallAuditSummary empty = service.summary(AUDITOR, new ToolCallAuditSummaryQuery(
            null, null, null, null, from, to));
        assertEquals(0, empty.totalEvents());
        assertEquals(0, empty.startedEvents());
        assertEquals(0, empty.completedEvents());
        assertEquals(0, empty.failedEvents());
        assertTrue(empty.tools().isEmpty());
        assertEquals(1, reads.get());

        // Equal bounds are a valid empty closed/open window.
        service.summary(AUDITOR, new ToolCallAuditSummaryQuery(
            null, null, null, null, from, from));
        assertEquals(2, reads.get());
    }

    @Test
    void summaryPassesTheTokenScopeAndNarrowingAndAggregatesByTool() {
        AtomicReference<String> scope = new AtomicReference<>();
        AtomicReference<ToolCallAuditFilter> filter = new AtomicReference<>();
        List<ToolCallAudit> events = List.of(
            new ToolCallAudit("run_1", "alice", "call_1", "lookup_customer",
                RunEventTypes.TOOL_CALL_STARTED, 1, NOW),
            new ToolCallAudit("run_1", "alice", "call_1", "lookup_customer",
                RunEventTypes.TOOL_CALL_COMPLETED, 2, NOW),
            new ToolCallAudit("run_1", "alice", "call_2", "lookup_customer",
                RunEventTypes.TOOL_CALL_FAILED, 3, NOW),
            new ToolCallAudit("run_1", "alice", "call_3", "create_note",
                RunEventTypes.TOOL_CALL_STARTED, 4, NOW),
            new ToolCallAudit("run_1", "alice", "call_4", "create_note",
                RunEventTypes.TOOL_CALL_STARTED, 5, NOW),
            new ToolCallAudit("run_1", "alice", "call_4", "create_note",
                RunEventTypes.TOOL_CALL_COMPLETED, 6, NOW),
            new ToolCallAudit("run_1", "alice", "call_5", null,
                RunEventTypes.TOOL_CALL_STARTED, 7, NOW)
        );
        ToolCallAuditService service = new ToolCallAuditService(
            (tenant, workspace, agent, narrowed, after, limit) -> {
                scope.set(tenant + "|" + workspace + "|" + agent);
                filter.set(narrowed);
                return events;
            });
        Instant from = NOW.minusSeconds(3600);
        Instant to = NOW.plusSeconds(3600);

        ToolCallAuditSummary summary = service.summary(AUDITOR,
            new ToolCallAuditSummaryQuery(null, null, null, null, from, to));

        assertEquals("tenant-a|workspace-1|agent-1", scope.get());
        assertEquals(new ToolCallAuditFilter(
            null, null, null, null, from, to), filter.get());
        assertEquals(7, summary.totalEvents());
        assertEquals(4, summary.startedEvents());
        assertEquals(2, summary.completedEvents());
        assertEquals(1, summary.failedEvents());
        // Ties sort by tool name; blank or missing names share the unknown group.
        assertEquals(List.of(
            new ToolCallAuditToolSummary("create_note", 3, 2, 1, 0),
            new ToolCallAuditToolSummary("lookup_customer", 3, 1, 1, 1),
            new ToolCallAuditToolSummary("unknown-tool", 1, 1, 0, 0)
        ), summary.tools());

        AtomicReference<ToolCallAuditFilter> narrowedFilter = new AtomicReference<>();
        ToolCallAuditService capturing = new ToolCallAuditService(
            (tenant, workspace, agent, narrowed, after, limit) -> {
                narrowedFilter.set(narrowed);
                return List.of();
            });
        capturing.summary(AUDITOR, new ToolCallAuditSummaryQuery(
            "run_9", "bob", "create_note", RunEventTypes.TOOL_CALL_COMPLETED, from, to));
        assertEquals(new ToolCallAuditFilter(
            "run_9", "bob", "create_note", RunEventTypes.TOOL_CALL_COMPLETED, from, to),
            narrowedFilter.get());
    }

    @Test
    void summaryDefaultStoreImplementationReadsEveryPageWithoutDuplicates() {
        List<ToolCallAudit> firstPage = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            firstPage.add(new ToolCallAudit("run_page", "alice", "call_" + i,
                "lookup_customer", RunEventTypes.TOOL_CALL_STARTED, i + 1,
                NOW.plusSeconds(i)));
        }
        ToolCallAudit last = firstPage.get(firstPage.size() - 1);
        ToolCallAuditCursor expectedAfter = new ToolCallAuditCursor(
            last.occurredAt(), last.sequence(), last.runId());
        AtomicReference<ToolCallAuditCursor> observedAfter = new AtomicReference<>();
        AtomicInteger reads = new AtomicInteger();
        AuditStore store = new AuditStore() {
            @Override
            public List<ToolCallAudit> findToolCalls(
                String tenantId,
                String workspaceId,
                String agentId,
                ToolCallAuditFilter filter,
                ToolCallAuditCursor after,
                int limit
            ) {
                return findToolCallsAll(filter, after, limit);
            }

            @Override
            public List<ToolCallAudit> findToolCallsAll(
                ToolCallAuditFilter filter,
                ToolCallAuditCursor after,
                int limit
            ) {
                assertEquals(500, limit);
                reads.incrementAndGet();
                if (after == null) {
                    return firstPage;
                }
                observedAfter.set(after);
                return List.of(new ToolCallAudit("run_page", "alice", "call_last",
                    "create_note", RunEventTypes.TOOL_CALL_COMPLETED, 501,
                    NOW.plusSeconds(3600)));
            }
        };
        ToolCallAuditService service = new ToolCallAuditService(store);

        ToolCallAuditSummary summary = service.summary(AUDITOR,
            new ToolCallAuditSummaryQuery(
                null, null, null, null, NOW.minusSeconds(1), NOW.plusSeconds(7200)));

        assertEquals(2, reads.get());
        assertEquals(expectedAfter, observedAfter.get());
        assertEquals(501, summary.totalEvents());
        assertEquals(500, summary.startedEvents());
        assertEquals(1, summary.completedEvents());
        assertEquals(0, summary.failedEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("lookup_customer", 500, 500, 0, 0),
            new ToolCallAuditToolSummary("create_note", 1, 0, 1, 0)
        ), summary.tools());

        ToolCallAuditTimeline timeline = service.timelineAll(
            new ToolCallAuditSummaryQuery(
                null, null, null, null, NOW.minusSeconds(1), NOW.plusSeconds(7200)),
            "hour");
        assertEquals(4, reads.get());
        assertEquals("hour", timeline.bucket());
        assertEquals(2, timeline.buckets().size());
        assertEquals(NOW, timeline.buckets().get(0).bucketStart());
        assertEquals(500, timeline.buckets().get(0).summary().totalEvents());
        assertEquals(500, timeline.buckets().get(0).summary().startedEvents());
        assertEquals(NOW.plusSeconds(3600), timeline.buckets().get(1).bucketStart());
        assertEquals(1, timeline.buckets().get(1).summary().totalEvents());
        assertEquals(1, timeline.buckets().get(1).summary().completedEvents());

        ToolCallAuditTimeline daily = service.timelineAll(
            new ToolCallAuditSummaryQuery(
                null, null, null, null, NOW.minusSeconds(1), NOW.plusSeconds(7200)),
            "day");
        assertEquals(6, reads.get());
        assertEquals("day", daily.bucket());
        assertEquals(1, daily.buckets().size());
        assertEquals(Instant.parse("2026-12-24T00:00:00Z"),
            daily.buckets().get(0).bucketStart());
        assertEquals(501, daily.buckets().get(0).summary().totalEvents());
        assertEquals(500, daily.buckets().get(0).summary().startedEvents());
        assertEquals(1, daily.buckets().get(0).summary().completedEvents());

        PlatformException invalidBucket = assertThrows(PlatformException.class,
            () -> service.timelineAll(
                new ToolCallAuditSummaryQuery(
                    null, null, null, null, NOW.minusSeconds(1), NOW.plusSeconds(7200)),
                "minute"));
        assertEquals(PlatformException.Code.INVALID_REQUEST, invalidBucket.code());
        assertEquals(6, reads.get(), "invalid bucket must not read the store");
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
