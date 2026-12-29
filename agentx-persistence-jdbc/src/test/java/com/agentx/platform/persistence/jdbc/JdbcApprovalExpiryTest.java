package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ApprovalCheckpoint;
import com.agentx.platform.core.approval.ApprovalCheckpointStatus;
import com.agentx.platform.core.approval.ApprovalCheckpointStore;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.AgentSession;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcApprovalExpiryTest {

    private static final Instant NOW = Instant.now();

    @Test
    void concurrentH2ExpiryEmitsOneDecisionAndNeverExpiresDecidedRows() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:expiry_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        Env env = env(dataSource);
        String runId = activeRun(env, "h2");
        env.approvals().createPending(approval(
            "apr_h2_expire", runId, "synthetic_write", NOW), NOW);
        env.approvals().createPending(approval(
            "apr_h2_approved", runId, "synthetic_write", NOW.plusSeconds(1)), NOW);
        assertEquals(ToolApprovalStatus.APPROVED,
            env.approvals().decide(
                "apr_h2_approved", ToolApprovalStatus.APPROVED, "carol",
                NOW.plusSeconds(2)).status());

        int expired = concurrentExpiry(env, NOW.plusSeconds(5)).size();

        assertEquals(1, expired);
        assertEquals(ToolApprovalStatus.EXPIRED,
            env.approvals().findById("apr_h2_expire").orElseThrow().status());
        assertEquals(ToolApprovalStatus.APPROVED,
            env.approvals().findById("apr_h2_approved").orElseThrow().status());
        assertEquals(1, count(env.jdbc(),
            "SELECT COUNT(*) FROM agentx_run_event WHERE run_id = ? "
                + "AND type = 'approval.decided' AND data_json LIKE '%\"expired\"%'",
            runId));
        assertEquals(0, (int) env.jdbc().queryForObject(
            "SELECT COUNT(*) FROM agentx_approval_checkpoint", Integer.class));
    }

    @Test
    void sqliteFileExpiryIsIdempotentAcrossRepeatedSweeps(@TempDir Path directory)
        throws Exception {
        String url = "jdbc:sqlite:" + directory.resolve("expiry.db").toAbsolutePath()
            .toString().replace('\\', '/');
        Env env = env(new DriverManagerDataSource(url));
        String runId = activeRun(env, "sqlite");
        env.approvals().createPending(approval(
            "apr_sqlite_expire", runId, "synthetic_write", NOW), NOW);

        assertEquals(1, env.approvals()
            .expirePendingBefore(NOW.plusSeconds(2), NOW.plusSeconds(3), 100).size());
        assertEquals(0, env.approvals()
            .expirePendingBefore(NOW.plusSeconds(2), NOW.plusSeconds(3), 100).size());

        assertEquals(ToolApprovalStatus.EXPIRED,
            env.approvals().findById("apr_sqlite_expire").orElseThrow().status());
        assertEquals(1, count(env.jdbc(),
            "SELECT COUNT(*) FROM agentx_run_event WHERE run_id = ? "
                + "AND type = 'approval.decided' AND data_json LIKE '%\"expired\"%'",
            runId));
    }

    @Test
    void orphanCheckpointsConvergeWithoutChangingTerminalRuns() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:cleanup_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        Env env = env(dataSource);

        String waitingRun = activeRun(env, "waiting");
        env.approvals().createPending(approval(
            "apr_waiting", waitingRun, "synthetic_write", NOW), NOW);
        env.checkpoints().createWaiting(ApprovalCheckpoint.waiting(
            "acp_waiting", "apr_waiting", waitingRun, null,
            "call_waiting", "synthetic_write", NOW));
        env.runs().fail(waitingRun, "worker", null, "terminal", NOW.plusSeconds(1));
        // Simulate the crash window where the Run reached a terminal state but
        // the checkpoint update did not commit. The sweeper must converge it.
        env.jdbc().update(
            "UPDATE agentx_approval_checkpoint SET status = 'WAITING_APPROVAL', "
                + "completed_at = NULL WHERE checkpoint_id = 'acp_waiting'");

        String claimedRun = activeRun(env, "claimed");
        env.approvals().createPending(approval(
            "apr_claimed", claimedRun, "synthetic_write", NOW), NOW);
        env.checkpoints().createWaiting(ApprovalCheckpoint.waiting(
            "acp_claimed", "apr_claimed", claimedRun, null,
            "call_claimed", "synthetic_write", NOW));
        env.approvals().decide(
            "apr_claimed", ToolApprovalStatus.APPROVED, "carol", NOW.plusSeconds(1));
        assertTrue(env.runs().releaseLeaseForSuspension(
            claimedRun, "worker", NOW.plusSeconds(1)));
        ApprovalCheckpoint claimed = env.checkpoints().claimResumable(
            "acp_claimed", "resume-worker", NOW.plusSeconds(2),
            NOW.plusSeconds(30)).orElseThrow();
        assertEquals(ApprovalCheckpointStatus.CLAIMED, claimed.status());
        env.runs().fail(claimedRun, "resume-worker", null, "terminal", NOW.plusSeconds(3));

        assertEquals(2, env.checkpoints().reconcileTerminalRuns(NOW.plusSeconds(4), 100));
        assertEquals(ApprovalCheckpointStatus.CANCELLED,
            env.checkpoints().findById("acp_waiting").orElseThrow().status());
        assertEquals(ApprovalCheckpointStatus.COMPLETED,
            env.checkpoints().findById("acp_claimed").orElseThrow().status());
        assertEquals(RunStatus.FAILED,
            env.runs().findById(waitingRun).orElseThrow().status());
        assertEquals(RunStatus.FAILED,
            env.runs().findById(claimedRun).orElseThrow().status());
        assertEquals(0, env.checkpoints().reconcileTerminalRuns(
            NOW.plusSeconds(5), 100));
    }

    private List<ToolApproval> concurrentExpiry(Env env, Instant cutoff) throws Exception {
        int callers = 6;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<List<ToolApproval>>> futures = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return env.approvals().expirePendingBefore(
                        cutoff, cutoff.plusSeconds(1), 100);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<ToolApproval> expired = new ArrayList<>();
            for (Future<List<ToolApproval>> future : futures) {
                expired.addAll(future.get(20, TimeUnit.SECONDS));
            }
            return expired;
        } finally {
            pool.shutdownNow();
        }
    }

    private Env env(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JsonMapper json = JsonMapper.builder().build();
        return new Env(
            jdbc,
            new JdbcRunStore(jdbc, transactions, json),
            new JdbcToolApprovalStore(jdbc, transactions, json),
            new JdbcApprovalCheckpointStore(jdbc, transactions));
    }

    private String activeRun(Env env, String prefix) {
        JsonMapper json = JsonMapper.builder().build();
        JdbcSessionRepository sessions = new JdbcSessionRepository(env.jdbc(), json);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String sessionId = "sess_" + prefix + "_" + suffix;
        Instant now = NOW;
        sessions.create(new AgentSession(
            sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "expiry", Map.of(), now, now));
        String runId = "run_" + prefix + "_" + suffix;
        env.runs().create(new AgentRun(
            runId, sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "write", RunStatus.QUEUED, null, null, now, null), null);
        env.runs().markRunning(runId, "worker", now, now.plusSeconds(120));
        return runId;
    }

    private static ToolApproval approval(
        String id,
        String runId,
        String tool,
        Instant createdAt
    ) {
        return new ToolApproval(
            id, runId, "call_" + id, tool, Map.of("note", "synthetic"),
            ToolApprovalStatus.PENDING, createdAt, null, null, null, null);
    }

    private static int count(JdbcTemplate jdbc, String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private record Env(
        JdbcTemplate jdbc,
        JdbcRunStore runs,
        ToolApprovalStore approvals,
        ApprovalCheckpointStore checkpoints
    ) {
    }
}
