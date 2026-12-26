package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.pricing.ModelCost;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditCursor;
import com.agentx.platform.core.audit.ToolCallAuditFilter;
import com.agentx.platform.core.audit.ToolCallAuditSummary;
import com.agentx.platform.core.audit.ToolCallAuditToolSummary;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcPersistenceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T04:00:00Z");
    private static final String WORKER = "worker-jdbc-test";
    private static final ToolCallAuditFilter ALL_AUDIT =
        new ToolCallAuditFilter(null, null, null, null, null, null);

    private JdbcSessionRepository sessions;
    private JdbcRunStore runs;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:persistence_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JsonMapper json = JsonMapper.builder().build();
        sessions = new JdbcSessionRepository(jdbc, json);
        runs = new JdbcRunStore(
            jdbc,
            transactions,
            json
        );
    }

    @Test
    void sessionContextRoundTripsThroughDatabase() {
        AgentSession session = new AgentSession(
            "sess_roundtrip", "tenant-a", "workspace-1", "alice", "agent-1",
            "Follow-up", java.util.Map.of("page", "customer:42", "count", 3),
            NOW, NOW.plusSeconds(1)
        );

        sessions.create(session);
        AgentSession loaded = sessions.findById(session.sessionId()).orElseThrow();

        assertEquals(session, loaded);
    }

    @Test
    void runTransitionAndEventsAreDurable() {
        AgentSession session = createSession("sess_durable");
        AgentRun queued = newRun("run_durable", session, NOW);

        runs.create(queued);
        runs.markRunning(queued.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        runs.appendMessageDelta(queued.runId(), WORKER, "hel", NOW.plusSeconds(2));
        runs.appendMessageDelta(queued.runId(), WORKER, "lo", NOW.plusSeconds(3));
        AgentRun completed = runs.succeed(queued.runId(), WORKER, "hello", NOW.plusSeconds(4));

        assertEquals(RunStatus.SUCCEEDED, completed.status());
        assertEquals("hello", completed.reply());
        assertEquals("hello", runs.findById(queued.runId()).orElseThrow().reply());
        assertEquals(
            List.of(RunEventTypes.RUN_QUEUED, RunEventTypes.RUN_STARTED,
                RunEventTypes.MESSAGE_DELTA, RunEventTypes.MESSAGE_DELTA,
                RunEventTypes.RUN_COMPLETED),
            runs.events(queued.runId()).stream().map(event -> event.type()).toList()
        );
        assertEquals(
            List.of(1L, 2L, 3L, 4L, 5L),
            runs.events(queued.runId()).stream().map(event -> event.sequence()).toList()
        );
    }

    @Test
    void invalidStateTransitionDoesNotAppendAnEvent() {
        AgentRun run = newRun("run_invalid", createSession("sess_invalid"), NOW);
        runs.create(run);
        runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        runs.succeed(run.runId(), WORKER, "done", NOW.plusSeconds(2));

        PlatformException error = assertThrows(PlatformException.class,
            () -> runs.fail(run.runId(), WORKER, null, "late", NOW.plusSeconds(3)));

        assertEquals(PlatformException.Code.CONFLICT, error.code());
        assertEquals(3, runs.events(run.runId()).size());
        assertEquals(RunStatus.SUCCEEDED, runs.findById(run.runId()).orElseThrow().status());
    }

    @Test
    void onlyOneConcurrentTerminalTransitionWins() throws Exception {
        AgentRun run = newRun("run_concurrent", createSession("sess_concurrent"), NOW);
        runs.create(run);
        runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<String> attempt = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            try {
                runs.succeed(run.runId(), WORKER, "winner", NOW.plusSeconds(2));
                return "success";
            } catch (PlatformException e) {
                return e.code().name();
            }
        };
        try {
            Future<String> first = executor.submit(attempt);
            Future<String> second = executor.submit(attempt);
            assertEquals(true, ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            List<String> outcomes = new ArrayList<>();
            outcomes.add(first.get(5, TimeUnit.SECONDS));
            outcomes.add(second.get(5, TimeUnit.SECONDS));

            assertEquals(1, outcomes.stream().filter("success"::equals).count());
            assertEquals(1, outcomes.stream().filter("CONFLICT"::equals).count());
            assertEquals(3, runs.events(run.runId()).size());
            assertEquals(RunEventTypes.RUN_COMPLETED,
                runs.events(run.runId()).get(runs.events(run.runId()).size() - 1).type());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void onlyOneConcurrentIdempotentStartCreatesARun() throws Exception {
        AgentSession session = createSession("sess_idempotent_race");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<String> attempt = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            AgentRun candidate = newRun(
                "run_" + UUID.randomUUID().toString().replace("-", ""), session, NOW);
            return runs.create(candidate, "same-key").run().runId();
        };
        try {
            Future<String> first = executor.submit(attempt);
            Future<String> second = executor.submit(attempt);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            String firstRun = first.get(5, TimeUnit.SECONDS);
            String secondRun = second.get(5, TimeUnit.SECONDS);

            assertEquals(firstRun, secondRun);
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM agentx_run WHERE session_id = ?",
                Long.class, session.sessionId()));
            assertEquals(1, runs.events(firstRun).size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failedRunKeepsPartialReplyAndHasNoCompletedAtBeforeTermination() {
        AgentRun run = newRun("run_failed", createSession("sess_failed"), NOW);
        runs.create(run);
        AgentRun running = runs.markRunning(
            run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        assertNull(running.completedAt());

        runs.appendMessageDelta(run.runId(), WORKER, "partial", NOW.plusSeconds(2));
        AgentRun failed = runs.fail(
            run.runId(), WORKER, "partial", "provider unavailable", NOW.plusSeconds(3));

        assertEquals(RunStatus.FAILED, failed.status());
        assertEquals("partial", failed.reply());
        assertEquals("provider unavailable", failed.error());
        assertEquals(4, runs.events(run.runId()).size());
        assertEquals(RunEventTypes.RUN_FAILED, runs.events(run.runId()).get(3).type());
    }

    @Test
    void leaseOwnerAndExpiryGuardEveryWorkerWrite() {
        AgentRun run = newRun("run_lease_guard", createSession("sess_lease_guard"), NOW);
        runs.create(run);
        runs.markRunning(run.runId(), "worker-a", NOW.plusSeconds(1), NOW.plusSeconds(10));

        assertTrue(runs.renewLease(
            run.runId(), "worker-a", NOW.plusSeconds(2), NOW.plusSeconds(20)));
        assertFalse(runs.renewLease(
            run.runId(), "worker-b", NOW.plusSeconds(3), NOW.plusSeconds(20)));
        assertThrows(PlatformException.class,
            () -> runs.appendMessageDelta(
                run.runId(), "worker-b", "foreign", NOW.plusSeconds(3)));

        runs.appendMessageDelta(run.runId(), "worker-a", "live", NOW.plusSeconds(15));
        assertThrows(PlatformException.class,
            () -> runs.appendMessageDelta(
                run.runId(), "worker-a", "expired", NOW.plusSeconds(21)));

        AgentRun completed = runs.succeed(
            run.runId(), "worker-a", "done", NOW.plusSeconds(15));
        assertEquals(RunStatus.SUCCEEDED, completed.status());
        assertThrows(PlatformException.class,
            () -> runs.succeed(run.runId(), "worker-a", "again", NOW.plusSeconds(16)));
    }

    @Test
    void toolEventsPersistStructuredDataWithLeaseFencing() {
        AgentRun run = newRun("run_tool_events", createSession("sess_tool_events"), NOW);
        runs.create(run);
        runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));

        runs.appendToolEvent(
            run.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_1", "lookup_customer", null, NOW.plusSeconds(2));
        assertThrows(PlatformException.class, () -> runs.appendToolEvent(
            run.runId(), "other-worker", RunEventTypes.TOOL_CALL_COMPLETED,
            "call_1", "lookup_customer", null, NOW.plusSeconds(3)));
        runs.appendToolEvent(
            run.runId(), WORKER, RunEventTypes.TOOL_CALL_FAILED,
            "call_1", "lookup_customer", "Tool call failed", NOW.plusSeconds(4));

        List<RunEvent> events = runs.events(run.runId());
        RunEvent started = events.get(2);
        RunEvent failed = events.get(3);
        assertEquals(RunEventTypes.TOOL_CALL_STARTED, started.type());
        assertEquals(Map.of("toolCallId", "call_1", "toolName", "lookup_customer"), started.data());
        assertNull(started.text());
        assertEquals("Tool call failed", failed.error());
        assertEquals(Map.of("toolCallId", "call_1", "toolName", "lookup_customer"), failed.data());
    }

    @Test
    void recentSucceededRunsAreNewestFirstAndSessionScoped() {
        AgentSession session = createSession("sess_history");
        AgentRun first = newRun("run_history_first", session, NOW.plusSeconds(10));
        AgentRun second = newRun("run_history_second", session, NOW.plusSeconds(20));
        AgentRun failed = newRun("run_history_failed", session, NOW.plusSeconds(30));
        AgentRun otherSession = newRun(
            "run_history_other", createSession("sess_history_other"), NOW.plusSeconds(40));
        for (AgentRun run : List.of(first, second, failed, otherSession)) {
            runs.create(run);
            runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(41), NOW.plusSeconds(200));
        }
        runs.succeed(first.runId(), WORKER, "first reply", NOW.plusSeconds(42));
        runs.succeed(second.runId(), WORKER, "second reply", NOW.plusSeconds(43));
        runs.fail(failed.runId(), WORKER, null, "expected failure", NOW.plusSeconds(44));
        runs.succeed(otherSession.runId(), WORKER, "other reply", NOW.plusSeconds(45));

        assertEquals(List.of(second.runId(), first.runId()),
            runs.recentSucceededRuns(
                session.sessionId(), "run_not_present", NOW.plusSeconds(100), 10).stream()
                .map(AgentRun::runId).toList());
        assertEquals(List.of(second.runId()),
            runs.recentSucceededRuns(
                session.sessionId(), "run_not_present", NOW.plusSeconds(100), 1).stream()
                .map(AgentRun::runId).toList());
        assertEquals(List.of(first.runId()),
            runs.recentSucceededRuns(
                session.sessionId(), second.runId(), NOW.plusSeconds(100), 10).stream()
                .map(AgentRun::runId).toList());
        assertEquals(0, runs.recentSucceededRuns(
            session.sessionId(), second.runId(), NOW.plusSeconds(100), 0).size());
        assertEquals(0, runs.recentSucceededRuns(
            session.sessionId(), "run_not_present", NOW.plusSeconds(42), 10).size());
    }

    @Test
    void modelUsageEventsPersistJsonNumbersUnderLeaseFencing() {
        AgentRun run = newRun("run_usage_event", createSession("sess_usage_event"), NOW);
        runs.create(run);
        runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        ModelUsage usage = new ModelUsage(
            "call_model_jdbc", "qwen-test", 10, 5, 2, 1, 3, 4, 15, 0.25);

        runs.appendModelUsage(run.runId(), WORKER, usage, NOW.plusSeconds(2));
        assertThrows(PlatformException.class, () ->
            runs.appendModelUsage(run.runId(), "other-worker", usage, NOW.plusSeconds(3)));

        var events = runs.events(run.runId());
        assertEquals(RunEventTypes.MODEL_USAGE, events.get(2).type());
        var data = events.get(2).data();
        assertEquals("call_model_jdbc", data.get("modelCallId"));
        assertEquals("qwen-test", data.get("modelName"));
        assertEquals(10L, ((Number) data.get("inputTokens")).longValue());
        assertEquals(5L, ((Number) data.get("outputTokens")).longValue());
        assertEquals(15L, ((Number) data.get("totalTokens")).longValue());
        assertEquals(0.25, data.get("timeSeconds"));
        assertNull(events.get(2).text());

        ModelCost cost = new ModelCost(
            "call_model_jdbc", "qwen-test", "USD",
            new BigDecimal("0.8"), new BigDecimal("2.0"),
            10, 5,
            new BigDecimal("0.000008000000"),
            new BigDecimal("0.000010000000"),
            new BigDecimal("0.000018000000")
        );
        runs.appendModelCost(run.runId(), WORKER, cost, NOW.plusSeconds(3));
        assertThrows(PlatformException.class, () ->
            runs.appendModelCost(run.runId(), "other-worker", cost, NOW.plusSeconds(4)));

        var withCost = runs.events(run.runId());
        assertEquals(4, withCost.size());
        assertEquals(RunEventTypes.MODEL_COST, withCost.get(3).type());
        var costData = withCost.get(3).data();
        assertEquals("call_model_jdbc", costData.get("modelCallId"));
        assertEquals("USD", costData.get("currency"));
        assertEquals(10L, ((Number) costData.get("inputTokens")).longValue());
        assertEquals(5L, ((Number) costData.get("outputTokens")).longValue());
        assertEquals(0, new BigDecimal(costData.get("totalCost").toString())
            .compareTo(new BigDecimal("0.000018")));
        assertNull(withCost.get(3).text());
        assertNull(withCost.get(3).error());
    }

    @Test
    void expiredLeaseIsFailedByReaperWithoutDuplicateEvent() {
        AgentRun run = newRun("run_lease_reaped", createSession("sess_lease_reaped"), NOW);
        runs.create(run);
        runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(5));

        assertThrows(PlatformException.class,
            () -> runs.appendMessageDelta(
                run.runId(), WORKER, "late", NOW.plusSeconds(6)));
        assertEquals(1, runs.failExpiredRuns(NOW.plusSeconds(6), 10));
        assertEquals(0, runs.failExpiredRuns(NOW.plusSeconds(7), 10));

        AgentRun failed = runs.findById(run.runId()).orElseThrow();
        assertEquals(RunStatus.FAILED, failed.status());
        assertEquals(RunStore.LEASE_EXPIRED_ERROR, failed.error());
        assertEquals(List.of(RunEventTypes.RUN_QUEUED, RunEventTypes.RUN_STARTED,
                RunEventTypes.RUN_FAILED),
            runs.events(run.runId()).stream().map(event -> event.type()).toList());
    }

    @Test
    void runRoleSnapshotRoundTripsAndIsPreservedByStateTransitions() {
        AgentSession session = createSession("sess_role_snapshot");
        AgentRun queued = new AgentRun(
            "run_role_snapshot", session.sessionId(), session.tenantId(), session.workspaceId(),
            session.externalUserId(), session.agentId(), "hello", RunStatus.QUEUED,
            null, null, NOW, null, Set.of("finance", "approver"));

        runs.create(queued, null);

        assertEquals(Set.of("finance", "approver"),
            runs.findById(queued.runId()).orElseThrow().roles());
        AgentRun running = runs.markRunning(
            queued.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        assertEquals(Set.of("finance", "approver"), running.roles());
        assertEquals(Set.of("finance", "approver"),
            runs.findById(queued.runId()).orElseThrow().roles());
        assertTrue(newRun("run_no_roles", session, NOW).roles().isEmpty());
    }

    @Test
    void auditStoreReadsOnlyScopedToolCallEventsNewestFirst() {
        AgentSession session = createSession("sess_audit");
        AgentRun run = newRun("run_audit", session, NOW);
        runs.create(run, null);
        runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        runs.appendToolEvent(run.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_a", "lookup_customer", null, NOW.plusSeconds(2));
        runs.appendToolEvent(run.runId(), WORKER, RunEventTypes.TOOL_CALL_COMPLETED,
            "call_a", "lookup_customer", null, NOW.plusSeconds(3));
        runs.appendToolEvent(run.runId(), WORKER, RunEventTypes.TOOL_CALL_FAILED,
            "call_b", "create_note", "safe failure", NOW.plusSeconds(4));
        runs.appendMessageDelta(run.runId(), WORKER, "secret reply", NOW.plusSeconds(5));

        JdbcAuditStore audit = new JdbcAuditStore(jdbc, JsonMapper.builder().build());
        List<ToolCallAudit> events =
            audit.findToolCalls("tenant-a", "workspace-1", "agent-1", ALL_AUDIT, null, 10);

        assertEquals(List.of("call_b", "call_a", "call_a"),
            events.stream().map(ToolCallAudit::toolCallId).toList());
        assertEquals(RunEventTypes.TOOL_CALL_FAILED, events.get(0).eventType());
        assertEquals("create_note", events.get(0).toolName());
        assertEquals("alice", events.get(0).externalUserId());
        assertEquals(1, audit.findToolCalls(
            "tenant-a", "workspace-1", "agent-1", ALL_AUDIT, null, 1).size());
        assertTrue(audit.findToolCalls(
            "tenant-b", "workspace-1", "agent-1", ALL_AUDIT, null, 10).isEmpty());
        assertTrue(audit.findToolCalls(
            "tenant-a", "workspace-2", "agent-1", ALL_AUDIT, null, 10).isEmpty());
        assertTrue(audit.findToolCalls(
            "tenant-a", "workspace-1", "agent-2", ALL_AUDIT, null, 10).isEmpty());
        assertFalse(events.toString().contains("secret"), "audit must not contain reply text");
        assertFalse(events.toString().contains("safe failure"), "audit must not contain tool errors");
    }

    @Test
    void auditStoreFiltersWithinScopeAndPaginatesWithStableKeysetCursor() {
        AgentSession aliceSession = createSession("sess_audit_filter");
        AgentSession bobSession = sessions.create(new AgentSession(
            "sess_audit_filter_bob", "tenant-a", "workspace-1", "bob", "agent-1",
            "test", Map.of(), NOW, NOW));
        AgentRun runA = newRun("run_audit_a", aliceSession, NOW);
        AgentRun runB = newRun("run_audit_b", bobSession, NOW);
        for (AgentRun run : List.of(runA, runB)) {
            runs.create(run, null);
            runs.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));
        }
        Instant t11 = NOW.plusSeconds(11);
        Instant t12 = NOW.plusSeconds(12);
        runs.appendToolEvent(runA.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_a1", "lookup_customer", null, t11);
        runs.appendToolEvent(runA.runId(), WORKER, RunEventTypes.TOOL_CALL_COMPLETED,
            "call_a2", "lookup_customer", null, t12);
        runs.appendToolEvent(runA.runId(), WORKER, RunEventTypes.TOOL_CALL_FAILED,
            "call_a3", "lookup_customer", "safe failure", t12);
        runs.appendToolEvent(runB.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_b1", "create_note", null, t11);
        runs.appendToolEvent(runB.runId(), WORKER, RunEventTypes.TOOL_CALL_COMPLETED,
            "call_b2", "create_note", null, t12);
        JdbcAuditStore audit = new JdbcAuditStore(jdbc, JsonMapper.builder().build());
        String tenant = "tenant-a";
        String workspace = "workspace-1";
        String agent = "agent-1";

        // Newest first, then sequence, then run id. The limit probe asks for
        // one extra row just like ToolCallAuditService does.
        List<ToolCallAudit> first = audit.findToolCalls(
            tenant, workspace, agent, ALL_AUDIT, null, 3);
        assertEquals(List.of("call_a3", "call_b2"), first.subList(0, 2).stream()
            .map(ToolCallAudit::toolCallId).toList());
        List<String> seen = new ArrayList<>();
        List<ToolCallAudit> page = first;
        ToolCallAuditCursor after = null;
        while (true) {
            List<ToolCallAudit> items = page.stream().limit(2).toList();
            seen.addAll(items.stream().map(ToolCallAudit::toolCallId).toList());
            ToolCallAudit last = items.get(items.size() - 1);
            after = ToolCallAuditCursor.decode(new ToolCallAuditCursor(
                last.occurredAt(), last.sequence(), last.runId()).encode());
            if (page.size() <= 2) {
                break;
            }
            page = audit.findToolCalls(tenant, workspace, agent, ALL_AUDIT, after, 3);
        }
        assertEquals(List.of("call_a3", "call_b2", "call_a2", "call_b1", "call_a1"), seen);
        assertTrue(audit.findToolCalls(
            tenant, workspace, agent, ALL_AUDIT, after, 3).isEmpty());

        assertEquals(List.of("call_b2", "call_a2"), audit.findToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, null, RunEventTypes.TOOL_CALL_COMPLETED,
                null, null),
            null, 10).stream().map(ToolCallAudit::toolCallId).toList());
        assertEquals(List.of("call_b2", "call_b1"), audit.findToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, "bob", null, null, null, null),
            null, 10).stream().map(ToolCallAudit::toolCallId).toList());
        assertEquals(List.of("call_a3", "call_a2", "call_a1"), audit.findToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter("run_audit_a", null, null, null, null, null),
            null, 10).stream().map(ToolCallAudit::toolCallId).toList());
        // toolName filtering is applied while scanning; only the limited
        // matches are returned even though other rows are newer.
        assertEquals(List.of("call_a3"), audit.findToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, "lookup_customer", null, null, null),
            null, 1).stream().map(ToolCallAudit::toolCallId).toList());
        assertEquals(List.of("call_b2", "call_b1"), audit.findToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, "create_note", null, null, null),
            null, 10).stream().map(ToolCallAudit::toolCallId).toList());
        // from is inclusive, to is exclusive and both use millisecond event time.
        assertEquals(List.of("call_b1", "call_a1"), audit.findToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, null, null, t11, t12),
            null, 10).stream().map(ToolCallAudit::toolCallId).toList());
        assertEquals(List.of("call_a2"), audit.findToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, "lookup_customer",
                RunEventTypes.TOOL_CALL_COMPLETED, t12, t12.plusSeconds(1)),
            null, 10).stream().map(ToolCallAudit::toolCallId).toList());
        // A filter cannot widen the token scope.
        assertTrue(audit.findToolCalls(
            "tenant-b", workspace, agent,
            new ToolCallAuditFilter("run_audit_a", null, null, null, null, null),
            null, 10).isEmpty());
    }

    @Test
    void auditSummaryAggregatesWithinScopeAndHonoursTheSameFilters() {
        AgentSession aliceSession = createSession("sess_audit_summary");
        AgentSession bobSession = sessions.create(new AgentSession(
            "sess_audit_summary_bob", "tenant-a", "workspace-1", "bob", "agent-1",
            "test", Map.of(), NOW, NOW));
        AgentRun runA = newRun("run_audit_sum_a", aliceSession, NOW);
        AgentRun runB = newRun("run_audit_sum_b", bobSession, NOW);
        for (AgentRun run : List.of(runA, runB)) {
            runs.create(run, null);
            runs.markRunning(
                run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(120));
        }
        Instant t11 = NOW.plusSeconds(11);
        Instant t12 = NOW.plusSeconds(12);
        Instant t13 = NOW.plusSeconds(13);
        Instant t14 = NOW.plusSeconds(14);
        runs.appendToolEvent(runA.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_a1", "lookup_customer", null, t11);
        runs.appendToolEvent(runA.runId(), WORKER, RunEventTypes.TOOL_CALL_COMPLETED,
            "call_a2", "lookup_customer", null, t12);
        runs.appendToolEvent(runA.runId(), WORKER, RunEventTypes.TOOL_CALL_FAILED,
            "call_a3", "lookup_customer", "safe failure", t13);
        runs.appendToolEvent(runA.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_a4", "create_note", null, t14);
        runs.appendToolEvent(runB.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_b1", "lookup_customer", null, t11);
        runs.appendToolEvent(runB.runId(), WORKER, RunEventTypes.TOOL_CALL_COMPLETED,
            "call_b2", "lookup_customer", null, t12);
        runs.appendToolEvent(runB.runId(), WORKER, RunEventTypes.TOOL_CALL_COMPLETED,
            "call_b3", "create_note", null, t13);
        JdbcAuditStore audit = new JdbcAuditStore(jdbc, JsonMapper.builder().build());
        String tenant = "tenant-a";
        String workspace = "workspace-1";
        String agent = "agent-1";
        Instant from = t11;
        Instant to = t14.plusSeconds(1);
        ToolCallAuditFilter window = new ToolCallAuditFilter(
            null, null, null, null, from, to);

        ToolCallAuditSummary all = audit.summarizeToolCalls(
            tenant, workspace, agent, window);

        assertEquals(7, all.totalEvents());
        assertEquals(3, all.startedEvents());
        assertEquals(3, all.completedEvents());
        assertEquals(1, all.failedEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("lookup_customer", 5, 2, 2, 1),
            new ToolCallAuditToolSummary("create_note", 2, 1, 1, 0)
        ), all.tools());
        assertFalse(all.toString().contains("safe failure"));

        // from is inclusive, to is exclusive; zero matches yields empty tools.
        ToolCallAuditSummary early = audit.summarizeToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, null, null, t11, t14));
        assertEquals(6, early.totalEvents());
        assertEquals(2, early.startedEvents());
        assertEquals(3, early.completedEvents());
        assertEquals(1, early.failedEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("lookup_customer", 5, 2, 2, 1),
            new ToolCallAuditToolSummary("create_note", 1, 0, 1, 0)
        ), early.tools());
        assertTrue(audit.summarizeToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, null, null, t13, t13)).tools().isEmpty());

        ToolCallAuditSummary failedOnly = audit.summarizeToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, null, RunEventTypes.TOOL_CALL_FAILED,
                from, to));
        assertEquals(1, failedOnly.totalEvents());
        assertEquals(0, failedOnly.startedEvents());
        assertEquals(0, failedOnly.completedEvents());
        assertEquals(1, failedOnly.failedEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("lookup_customer", 1, 0, 0, 1)
        ), failedOnly.tools());

        ToolCallAuditSummary bob = audit.summarizeToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, "bob", null, null, from, to));
        assertEquals(3, bob.totalEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("lookup_customer", 2, 1, 1, 0),
            new ToolCallAuditToolSummary("create_note", 1, 0, 1, 0)
        ), bob.tools());

        ToolCallAuditSummary runASummary = audit.summarizeToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(runA.runId(), null, null, null, from, to));
        assertEquals(4, runASummary.totalEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("lookup_customer", 3, 1, 1, 1),
            new ToolCallAuditToolSummary("create_note", 1, 1, 0, 0)
        ), runASummary.tools());

        ToolCallAuditSummary onlyCreateNote = audit.summarizeToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, "create_note", null, from, to));
        assertEquals(2, onlyCreateNote.totalEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("create_note", 2, 1, 1, 0)
        ), onlyCreateNote.tools());
        assertTrue(audit.summarizeToolCalls(
            tenant, workspace, agent,
            new ToolCallAuditFilter(null, null, "missing_tool", null, from, to))
            .tools().isEmpty());

        for (String[] scope : List.of(
            new String[]{"tenant-b", workspace, agent},
            new String[]{tenant, "workspace-2", agent},
            new String[]{tenant, workspace, "agent-2"}
        )) {
            ToolCallAuditSummary other = audit.summarizeToolCalls(
                scope[0], scope[1], scope[2],
                new ToolCallAuditFilter(null, null, null, null, from, to));
            assertEquals(0, other.totalEvents());
            assertTrue(other.tools().isEmpty());
        }

        AgentSession otherTenantSession = sessions.create(new AgentSession(
            "sess_audit_summary_other_tenant", "tenant-b", "workspace-1", "carol", "agent-1",
            "test", Map.of(), NOW, NOW));
        AgentRun otherTenantRun = newRun("run_audit_sum_other_tenant", otherTenantSession, NOW);
        runs.create(otherTenantRun, null);
        runs.markRunning(
            otherTenantRun.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(120));
        runs.appendToolEvent(otherTenantRun.runId(), WORKER, RunEventTypes.TOOL_CALL_STARTED,
            "call_other_1", "lookup_customer", null, t12);

        ToolCallAuditSummary global = audit.summarizeAllToolCalls(window);
        assertEquals(8, global.totalEvents());
        assertEquals(List.of(
            new ToolCallAuditToolSummary("lookup_customer", 6, 3, 2, 1),
            new ToolCallAuditToolSummary("create_note", 2, 1, 1, 0)
        ), global.tools());

        List<ToolCallAudit> allRows = audit.findToolCallsAll(window, null, 20);
        assertEquals(8, allRows.size());
        assertTrue(allRows.stream().anyMatch(
            row -> row.runId().equals(otherTenantRun.runId())));
        List<ToolCallAudit> firstPage = audit.findToolCallsAll(window, null, 3);
        assertEquals(3, firstPage.size());
        ToolCallAudit last = firstPage.get(firstPage.size() - 1);
        List<ToolCallAudit> nextPage = audit.findToolCallsAll(
            window,
            new ToolCallAuditCursor(last.occurredAt(), last.sequence(), last.runId()),
            20);
        assertEquals(5, nextPage.size());
        assertTrue(nextPage.stream().noneMatch(firstPage::contains));
    }

    private AgentSession createSession(String sessionId) {
        AgentSession session = new AgentSession(
            sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "test", java.util.Map.of(), NOW, NOW
        );
        return sessions.create(session);
    }

    private static AgentRun newRun(String runId, AgentSession session, Instant createdAt) {
        return new AgentRun(
            runId, session.sessionId(), session.tenantId(), session.workspaceId(),
            session.externalUserId(), session.agentId(), "hello", RunStatus.QUEUED,
            null, null, createdAt, null
        );
    }
}
