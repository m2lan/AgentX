package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ApprovalCheckpoint;
import com.agentx.platform.core.approval.ApprovalCheckpointStatus;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.AgentSession;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcApprovalCheckpointStoreTest {

    @Test
    void approvalCanBeDecidedWithoutALiveRunLeaseButOnlyOneWorkerCanClaimResume() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:checkpoint_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JsonMapper json = JsonMapper.builder().build();
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcRunStore runs = new JdbcRunStore(jdbc, transactions, json);
        JdbcSessionRepository sessions = new JdbcSessionRepository(jdbc, json);
        JdbcToolApprovalStore approvals = new JdbcToolApprovalStore(jdbc, transactions, json);
        JdbcApprovalCheckpointStore checkpoints =
            new JdbcApprovalCheckpointStore(jdbc, transactions);
        Instant now = Instant.parse("2026-12-29T00:00:00Z");

        AgentSession session = new AgentSession(
            "sess_checkpoint", "tenant-a", "workspace-1", "alice", "agent-1",
            "durable", Map.of(), now, now);
        sessions.create(session);
        AgentRun queued = new AgentRun(
            "run_checkpoint", session.sessionId(), "tenant-a", "workspace-1",
            "alice", "agent-1", "write something", RunStatus.QUEUED,
            null, null, now, null);
        runs.create(queued, null);
        runs.markRunning(queued.runId(), "initial-worker", now, now.plusSeconds(30));
        String approvalId = "apr_checkpoint";
        approvals.createPending(new ToolApproval(
            approvalId, queued.runId(), "call_checkpoint", "synthetic_write",
            Map.of("note", "must-not-enter-checkpoint"), ToolApprovalStatus.PENDING,
            now, null, null, null, null), now);
        ApprovalCheckpoint checkpoint = ApprovalCheckpoint.waiting(
            "acp_checkpoint", approvalId, queued.runId(), null,
            "call_checkpoint", "synthetic_write", now);
        checkpoints.createWaiting(checkpoint);

        // A durable suspension releases the worker's Run lease. Decisions must
        // still work for this RUNNING run because its checkpoint is waiting.
        assertTrue(runs.releaseLeaseForSuspension(queued.runId(), "initial-worker", now));
        assertTrue(checkpoints.findResumable(now, 10).isEmpty(),
            "PENDING approval is not resumable yet");
        ToolApproval approved = approvals.decide(
            approvalId, ToolApprovalStatus.APPROVED, "carol", now.plusSeconds(1));
        assertEquals(ToolApprovalStatus.APPROVED, approved.status());
        assertEquals(1, checkpoints.findResumable(now.plusSeconds(1), 10).size());
        assertFalse(runs.releaseLeaseForSuspension(queued.runId(), "initial-worker", now),
            "releasing an already released lease is a conditional no-op");

        int callers = 10;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<ApprovalCheckpoint>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                String worker = "worker-" + i;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return checkpoints.claimResumable(
                        checkpoint.checkpointId(), worker, now.plusSeconds(2),
                        now.plusSeconds(30)).orElse(null);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<ApprovalCheckpoint> winners = new ArrayList<>();
            for (Future<ApprovalCheckpoint> result : results) {
                ApprovalCheckpoint winner = result.get(20, TimeUnit.SECONDS);
                if (winner != null) {
                    winners.add(winner);
                }
            }
            assertEquals(1, winners.size());
            ApprovalCheckpoint claimed = winners.get(0);
            assertEquals(ApprovalCheckpointStatus.CLAIMED, claimed.status());
            assertEquals(1, claimed.attempts());
            assertEquals("worker", claimed.claimedBy().substring(0, 6));
            assertTrue(runs.renewLease(
                queued.runId(), claimed.claimedBy(), now.plusSeconds(2), now.plusSeconds(40)));
            assertFalse(runs.renewLease(
                queued.runId(), "stranger", now.plusSeconds(2), now.plusSeconds(40)));
            assertTrue(checkpoints.findResumable(now.plusSeconds(2), 10).isEmpty(),
                "a live Run lease fences other resume workers");
            ApprovalCheckpoint completed = checkpoints.complete(
                checkpoint.checkpointId(), "sha256:result", now.plusSeconds(3));
            assertEquals(ApprovalCheckpointStatus.COMPLETED, completed.status());
            assertEquals("sha256:result", completed.confirmedResultDigest());
            assertEquals(1, checkpoints.findById("acp_checkpoint").orElseThrow().attempts());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_approval_checkpoint WHERE confirmed_result_digest LIKE '%must-not%'",
            Integer.class));
    }

    @Test
    void cancellingRunCancelsWaitingCheckpoint() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:checkpoint_cancel_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JsonMapper json = JsonMapper.builder().build();
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcRunStore runs = new JdbcRunStore(jdbc, transactions, json);
        JdbcSessionRepository sessions = new JdbcSessionRepository(jdbc, json);
        JdbcToolApprovalStore approvals = new JdbcToolApprovalStore(jdbc, transactions, json);
        JdbcApprovalCheckpointStore checkpoints =
            new JdbcApprovalCheckpointStore(jdbc, transactions);
        Instant now = Instant.parse("2026-12-29T00:00:00Z");

        AgentSession session = new AgentSession(
            "sess_cancel", "tenant-a", "workspace-1", "alice", "agent-1",
            "cancel", Map.of(), now, now);
        sessions.create(session);
        AgentRun queued = new AgentRun(
            "run_cancel", session.sessionId(), "tenant-a", "workspace-1",
            "alice", "agent-1", "write something", RunStatus.QUEUED,
            null, null, now, null);
        runs.create(queued, null);
        runs.markRunning(queued.runId(), "initial-worker", now, now.plusSeconds(30));
        approvals.createPending(new ToolApproval(
            "apr_cancel", queued.runId(), "call_cancel", "synthetic_write",
            Map.of(), ToolApprovalStatus.PENDING, now, null, null, null, null), now);
        checkpoints.createWaiting(ApprovalCheckpoint.waiting(
            "acp_cancel", "apr_cancel", queued.runId(), null,
            "call_cancel", "synthetic_write", now));
        runs.releaseLeaseForSuspension(queued.runId(), "initial-worker", now);

        AgentRun cancelled = runs.cancel(queued.runId(), now.plusSeconds(5));
        assertEquals(RunStatus.CANCELLED, cancelled.status());
        ApprovalCheckpoint after = checkpoints.findById("acp_cancel").orElseThrow();
        assertEquals(ApprovalCheckpointStatus.CANCELLED, after.status());
        assertNotNull(after.completedAt());
    }
}
