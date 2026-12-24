package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApprovalEventAndRetentionTest {

    private JdbcTemplate jdbc;
    private RunStore runs;
    private JdbcSessionRepository sessions;
    private ToolApprovalStore approvals;
    private com.agentx.platform.core.approval.ToolApprovalService service;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:appr_events_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JsonMapper json = JsonMapper.builder().build();
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        runs = new JdbcRunStore(jdbc, transactions, json);
        sessions = new JdbcSessionRepository(jdbc, json);
        approvals = new JdbcToolApprovalStore(jdbc, transactions, json);
        service = new com.agentx.platform.core.approval.ToolApprovalService(
            runs, approvals, Clock.systemUTC(), Duration.ofSeconds(5), Duration.ofMillis(20));
    }

    @Test
    void approvalLifecycleEmitsPublicEventsWithoutArgumentsAndOnlyOnRealTransitions() {
        AgentRun running = runningRun();
        ToolApproval first = pending(running.runId(), "apr_1", "secret-value-1");

        approvals.createPending(first, Instant.now());
        assertEquals(ToolApprovalStatus.APPROVED, approvals.decide(
            "apr_1", ToolApprovalStatus.APPROVED, "alice", Instant.now()).status());
        // Repeated identical decision returns current row without duplicating events.
        assertEquals(ToolApprovalStatus.APPROVED, approvals.decide(
            "apr_1", ToolApprovalStatus.APPROVED, "alice", Instant.now()).status());
        approvals.complete("apr_1", true, Instant.now());

        approvals.createPending(pending(running.runId(), "apr_2", "secret-value-2"), Instant.now());
        approvals.decide("apr_2", ToolApprovalStatus.REJECTED, "alice", Instant.now());

        approvals.createPending(pending(running.runId(), "apr_3", "secret-value-3"), Instant.now());
        approvals.expire("apr_3", Instant.now());

        approvals.createPending(pending(running.runId(), "apr_4", "secret-value-4"), Instant.now());
        runs.cancel(running.runId(), Instant.now());
        // Normalizing list on an already-cancelled run must not emit more events.
        service.list(running.runId());

        List<RunEvent> events = runs.events(running.runId());
        List<RunEvent> approvalEvents = events.stream()
            .filter(e -> e.type().startsWith("approval.")).toList();

        assertEquals(List.of(
            RunEventTypes.APPROVAL_REQUESTED, RunEventTypes.APPROVAL_DECIDED,
            RunEventTypes.APPROVAL_REQUESTED, RunEventTypes.APPROVAL_DECIDED,
            RunEventTypes.APPROVAL_REQUESTED, RunEventTypes.APPROVAL_DECIDED,
            RunEventTypes.APPROVAL_REQUESTED, RunEventTypes.APPROVAL_DECIDED
        ), approvalEvents.stream().map(RunEvent::type).toList());

        assertEquals(List.of("pending", "approved", "pending", "rejected",
                "pending", "expired", "pending", "cancelled"),
            approvalEvents.stream().map(e -> String.valueOf(e.data().get("status"))).toList());

        for (int i = 0; i < events.size(); i++) {
            assertEquals(i + 1, events.get(i).sequence());
        }
        for (RunEvent event : approvalEvents) {
            assertEquals(4, event.data().size(), "approval events carry only 4 safe fields");
            assertFalse(event.data().containsKey("arguments"));
        }
        assertTrue(events.stream().noneMatch(e ->
            (e.text() != null && e.text().contains("secret-value"))
                || (e.data() != null && e.data().toString().contains("secret-value"))));
    }

    @Test
    void retentionRedactsOnlyOldTerminalArgumentsAndKeepsAuditRows() {
        AgentRun running = runningRun();
        Instant now = Instant.now();
        Instant old = now.minusSeconds(7_200);
        Instant cutoff = now.minusSeconds(3_600);

        ToolApproval oldRejected = pending(running.runId(), "apr_old_rej", "s1");
        approvals.createPending(oldRejected, now);
        approvals.decide("apr_old_rej", ToolApprovalStatus.REJECTED, "alice", old.plusSeconds(5));

        ToolApproval oldExecuted = pending(running.runId(), "apr_old_exec", "s2");
        approvals.createPending(oldExecuted, now);
        approvals.decide("apr_old_exec", ToolApprovalStatus.APPROVED, "alice", old.plusSeconds(5));
        approvals.complete("apr_old_exec", true, old.plusSeconds(30));

        ToolApproval oldExpired = pending(running.runId(), "apr_old_exp", "s3");
        approvals.createPending(oldExpired, now);
        jdbc.update("UPDATE agentx_tool_approval SET status = 'EXPIRED', decided_at = ? WHERE approval_id = ?",
            old.toEpochMilli(), "apr_old_exp");

        ToolApproval recentRejected = pending(running.runId(), "apr_recent_rej", "s4");
        approvals.createPending(recentRejected, now);
        approvals.decide("apr_recent_rej", ToolApprovalStatus.REJECTED, "alice", now);

        ToolApproval pendingOld = pending(running.runId(), "apr_still_pending", "s5");
        jdbc.update(
            """
                INSERT INTO agentx_tool_approval
                    (approval_id, run_id, tool_call_id, tool_name, arguments_json, status, created_at)
                VALUES (?, ?, ?, ?, ?, 'PENDING', ?)
                """,
            pendingOld.approvalId(), running.runId(), pendingOld.toolCallId(), pendingOld.toolName(),
            "{\"note\":\"s5\"}", old.toEpochMilli());

        ToolApproval approvedNotDone = pending(running.runId(), "apr_approved_not_done", "s6");
        jdbc.update(
            """
                INSERT INTO agentx_tool_approval
                    (approval_id, run_id, tool_call_id, tool_name, arguments_json, status, created_at, decided_at)
                VALUES (?, ?, ?, ?, ?, 'APPROVED', ?, ?)
                """,
            approvedNotDone.approvalId(), running.runId(), approvedNotDone.toolCallId(),
            approvedNotDone.toolName(), "{\"note\":\"s6\"}",
            old.toEpochMilli(), old.toEpochMilli());

        assertEquals(3, service.redactTerminalArgumentsBefore(cutoff));
        assertEquals(0, service.redactTerminalArgumentsBefore(cutoff), "redaction is idempotent");

        Map<String, ToolApproval> byId = service.list(running.runId()).stream()
            .collect(java.util.stream.Collectors.toMap(ToolApproval::approvalId, a -> a));

        assertTrue(byId.get("apr_old_rej").arguments().isEmpty());
        assertTrue(byId.get("apr_old_exec").arguments().isEmpty());
        assertTrue(byId.get("apr_old_exp").arguments().isEmpty());
        assertEquals(Map.of("note", "s4"), byId.get("apr_recent_rej").arguments());
        assertEquals(Map.of("note", "s5"), byId.get("apr_still_pending").arguments());
        assertEquals(Map.of("note", "s6"), byId.get("apr_approved_not_done").arguments());
        assertEquals(ToolApprovalStatus.REJECTED, byId.get("apr_old_rej").status());
        assertEquals(ToolApprovalStatus.EXECUTED, byId.get("apr_old_exec").status());
        assertEquals(6, service.list(running.runId()).size(), "audit rows are retained");
    }

    @Test
    void concurrentCreatePendingAndCancelNeverLeavePendingOnCancelledRun() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int iteration = 0; iteration < 25; iteration++) {
                AgentRun running = runningRun();
                String approvalId = "apr_race_" + iteration;
                ToolApproval candidate = pending(running.runId(), approvalId, "race");
                AtomicInteger errors = new AtomicInteger();
                var start = new java.util.concurrent.CountDownLatch(1);
                var f1 = pool.submit(() -> {
                    start.await();
                    try {
                        approvals.createPending(candidate, Instant.now());
                    } catch (RuntimeException expectedConflict) {
                        errors.incrementAndGet();
                    }
                    return null;
                });
                var f2 = pool.submit(() -> {
                    start.await();
                    runs.cancel(running.runId(), Instant.now());
                    return null;
                });
                start.countDown();
                f1.get(3, TimeUnit.SECONDS);
                f2.get(3, TimeUnit.SECONDS);

                assertEquals(RunStatus.CANCELLED, runs.findById(running.runId()).orElseThrow().status());
                List<ToolApproval> rows = service.list(running.runId());
                assertTrue(rows.stream().noneMatch(a -> a.status() == ToolApprovalStatus.PENDING),
                    "cancelled run must never keep a PENDING approval: " + rows);
                long decidedEvents = runs.events(running.runId()).stream()
                    .filter(e -> RunEventTypes.APPROVAL_DECIDED.equals(e.type())).count();
                assertEquals(rows.size(), decidedEvents,
                    "each cancelled approval emits exactly one approval.decided event");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private AgentRun runningRun() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        Instant now = Instant.now();
        String sessionId = "sess_" + suffix;
        sessions.create(new AgentSession(
            sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "approval events", Map.of(), now, now));
        AgentRun queued = new AgentRun(
            "run_" + suffix, sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "do write", RunStatus.QUEUED, null, null, now, null);
        runs.create(queued, null);
        return runs.markRunning(queued.runId(), "worker-1", now, now.plusSeconds(60));
    }

    private static ToolApproval pending(String runId, String approvalId, String secretNote) {
        return new ToolApproval(
            approvalId, runId, "call_" + approvalId, "create_refund",
            Map.of("note", secretNote), ToolApprovalStatus.PENDING,
            Instant.now(), null, null, null, null);
    }
}
