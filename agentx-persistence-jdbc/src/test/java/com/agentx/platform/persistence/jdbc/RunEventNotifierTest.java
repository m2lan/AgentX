package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.event.RunEventNotifier;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.protocol.RunEvent;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the run-event notification port is invoked on every event-append
 * path with only the run id, and that a failing notification never breaks the
 * persisted event or the surrounding transaction.
 */
class RunEventNotifierTest {

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private JsonMapper json;
    private Instant now;

    @BeforeEach
    void setUp() {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:notifier_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        h2.setPassword("");
        dataSource = h2;
        jdbc = new JdbcTemplate(h2);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(h2));
        new JdbcSchemaMigrator(h2, jdbc, transactions, Clock.systemUTC()).migrate();
        json = JsonMapper.builder().build();
        now = Instant.parse("2026-12-29T00:00:00Z");
        new JdbcSessionRepository(jdbc, json).create(new AgentSession(
            "sess_notify", "tenant-a", "workspace-1", "alice", "agent-1",
            "notify", Map.of(), now, now));
    }

    @Test
    void everyEventAppendPathNotifiesOnceWithOnlyRunId() {
        List<String> hints = new ArrayList<>();
        RunEventNotifier notifier = hints::add;
        JdbcRunStore runs = new JdbcRunStore(jdbc, transactions, json, notifier);
        JdbcToolApprovalStore approvals =
            new JdbcToolApprovalStore(jdbc, transactions, json, notifier);
        String runId = "run_notify";
        runs.create(queued(runId), null);
        runs.markRunning(runId, "worker-1", now.plusSeconds(1), now.plusSeconds(60));
        runs.appendMessageDelta(runId, "worker-1", "sensitive delta text", now.plusSeconds(2));
        approvals.createPending(new ToolApproval(
            "apr_notify", runId, "call_notify", "write_tool",
            Map.of("secret", "argument-value"), ToolApprovalStatus.PENDING,
            now.plusSeconds(3), null, null, null, null), now.plusSeconds(3));
        approvals.decide(
            "apr_notify", ToolApprovalStatus.APPROVED, "approver-1", now.plusSeconds(4));
        runs.succeed(runId, "worker-1", "final reply", now.plusSeconds(5));

        List<RunEvent> events = runs.events(runId);
        assertEquals(6, events.size(),
            "queued, started, delta, approval.requested, approval.decided, completed");
        assertEquals(events.size(), hints.size());
        assertTrue(hints.stream().allMatch(runId::equals),
            "the notifier payload must be the run id only");
        assertFalse(hints.toString().contains("sensitive"),
            "event text and tool arguments must never reach the notifier");
        assertFalse(hints.toString().contains("write_tool"));
    }

    @Test
    void notifierExceptionIsSwallowedAndEventsStillPersist() {
        RunEventNotifier failing = runId -> {
            throw new IllegalStateException("notification backend is down");
        };
        JdbcRunStore runs = new JdbcRunStore(jdbc, transactions, json, failing);
        String runId = "run_failing_notifier";
        runs.create(queued(runId), null);
        runs.markRunning(runId, "worker-1", now.plusSeconds(1), now.plusSeconds(60));
        runs.appendMessageDelta(runId, "worker-1", "hello", now.plusSeconds(2));
        runs.succeed(runId, "worker-1", "hello", now.plusSeconds(3));

        assertEquals(4, runs.events(runId).size());
        assertEquals(RunStatus.SUCCEEDED, runs.findById(runId).orElseThrow().status());
    }

    @Test
    void pgNotifierOnNonPostgresDatabaseIsContainedAndKeepsOuterTransactionUsable() {
        assertFalse(JdbcPostgresSupport.isPostgres(dataSource));
        RunEventNotifier notifier = new JdbcPgRunEventNotifier(dataSource);
        JdbcRunStore runs = new JdbcRunStore(jdbc, transactions, json, notifier);
        String runId = "run_pg_notifier_on_h2";
        runs.create(queued(runId), null);
        runs.markRunning(runId, "worker-1", now.plusSeconds(1), now.plusSeconds(60));

        // pg_notify does not exist on H2: the failed hint must be rolled back
        // to its savepoint and must not abort the caller's transaction.
        transactions.executeWithoutResult(status -> {
            runs.appendMessageDelta(runId, "worker-1", "inside outer tx", now.plusSeconds(2));
            jdbc.update("UPDATE agentx_run SET reply = ? WHERE run_id = ?", "outer-commit", runId);
        });
        assertEquals("outer-commit", jdbc.queryForObject(
            "SELECT reply FROM agentx_run WHERE run_id = ?", String.class, runId));
        runs.succeed(runId, "worker-1", "done", now.plusSeconds(3));
        assertEquals(4, runs.events(runId).size());
    }

    private AgentRun queued(String runId) {
        return new AgentRun(
            runId, "sess_notify", "tenant-a", "workspace-1", "alice", "agent-1",
            "prompt text", RunStatus.QUEUED, null, null, now, null);
    }
}
