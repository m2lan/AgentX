package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ApprovalAccessPolicy;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalWaitListener;
import com.agentx.platform.core.approval.PendingApprovalCursor;
import com.agentx.platform.core.approval.PendingApprovalPage;
import com.agentx.platform.core.approval.PendingApprovalQuery;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolApprovalServiceTest {

    private JdbcRunStore runs;
    private JdbcToolApprovalStore approvals;
    private JdbcSessionRepository sessions;
    private JsonMapper json;
    private ToolApprovalService service;
    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:approval_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        json = JsonMapper.builder().build();
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        runs = new JdbcRunStore(jdbc, transactions, json);
        sessions = new JdbcSessionRepository(jdbc, json);
        approvals = new JdbcToolApprovalStore(jdbc, json);
        service = new ToolApprovalService(
            runs, approvals, Clock.systemUTC(), Duration.ofSeconds(5), Duration.ofMillis(20));
        executor = Executors.newSingleThreadExecutor();
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Test
    void approvalBlocksTheWriteUntilTheOwnerApprovesAndCompletionIsRecorded() throws Exception {
        CreatedRun created = runningRun();

        Future<ToolApproval> waiting = executor.submit(
            () -> service.requestApproval(created.invocation()));
        ToolApproval pending = awaitPending(created.run().runId());
        assertEquals(ToolApprovalStatus.PENDING, pending.status());
        assertEquals(Map.of("orderId", "o-1", "amount", 42), pending.arguments());

        ToolApproval approved = service.decide(
            created.run().runId(), pending.approvalId(), true, "alice");

        assertEquals(ToolApprovalStatus.APPROVED, approved.status());
        assertEquals("alice", approved.decidedBy());
        ToolApproval resumed = waiting.get(2, TimeUnit.SECONDS);
        assertEquals(ToolApprovalStatus.APPROVED, resumed.status());

        service.complete(pending.approvalId(), true);
        ToolApproval completed = service.list(created.run().runId()).get(0);
        assertEquals(ToolApprovalStatus.EXECUTED, completed.status());
        assertNotNull(completed.completedAt());
        assertEquals(List.of(completed.approvalId()),
            service.list(created.run().runId(), "executed").stream()
                .map(ToolApproval::approvalId).toList());
        assertTrue(service.list(created.run().runId(), "PENDING").isEmpty());
        assertEquals(List.of(completed.approvalId()),
            service.list(created.run().runId(), "EXECUTED", " create_refund ").stream()
                .map(ToolApproval::approvalId).toList());
        assertTrue(service.list(created.run().runId(), null, "create_note").isEmpty());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.list(created.run().runId(), null, "   ")).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.list(created.run().runId(), null, "x".repeat(129))).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.list(created.run().runId(), "bogus")).code());
    }

    @Test
    void quorumNeedsDistinctApproversAndLeavesTheRunWaitingUntilThreshold() throws Exception {
        CreatedRun created = runningRun();
        ToolApprovalService quorum = new ToolApprovalService(
            runs, approvals, Clock.systemUTC(), Duration.ofSeconds(5), Duration.ofMillis(20),
            new ApprovalAccessPolicy(false), ToolApprovalWaitListener.none(), 2);
        Future<ToolApproval> waiting = executor.submit(
            () -> quorum.requestApproval(created.invocation()));
        ToolApproval pending = awaitPending(created.run().runId());
        assertEquals(0, quorum.approvalCount(pending.approvalId()));
        assertEquals(2, quorum.requiredApprovals());

        ToolApproval first = quorum.decide(
            created.run().runId(), pending.approvalId(), true, "alice", "first review");
        assertEquals(ToolApprovalStatus.PENDING, first.status());
        assertEquals(1, quorum.approvalCount(pending.approvalId()));
        assertNull(first.decidedAt());
        assertNull(first.decisionReason());

        ToolApproval duplicate = quorum.decide(
            created.run().runId(), pending.approvalId(), true, "alice");
        assertEquals(ToolApprovalStatus.PENDING, duplicate.status());
        assertEquals(1, quorum.approvalCount(pending.approvalId()));

        ToolApproval approved = quorum.decide(
            created.run().runId(), pending.approvalId(), true, "bob", "second review");
        assertEquals(ToolApprovalStatus.APPROVED, approved.status());
        assertEquals("bob", approved.decidedBy());
        assertEquals("second review", approved.decisionReason());
        assertEquals(2, quorum.approvalCount(pending.approvalId()));
        ToolApproval resumed = waiting.get(2, TimeUnit.SECONDS);
        assertEquals(ToolApprovalStatus.APPROVED, resumed.status());

        Principal owner = new Principal(
            "tenant-a", "workspace-1", "alice", "agent-1", "embed",
            Instant.now().plusSeconds(60), Set.of());
        var votes = quorum.votes(owner, created.run().runId(), pending.approvalId());
        assertEquals(2, votes.size());
        assertEquals("alice", votes.get(0).approverExternalUserId());
        assertEquals("first review", votes.get(0).reason());
        assertEquals("bob", votes.get(1).approverExternalUserId());
        assertEquals("second review", votes.get(1).reason());
        assertEquals("second review", quorum.votes(
            owner, created.run().runId(), pending.approvalId()).get(1).reason());
        var limitedVotes = quorum.votes(
            owner, created.run().runId(), pending.approvalId(), 1);
        assertEquals(1, limitedVotes.size());
        assertEquals("alice", limitedVotes.get(0).approverExternalUserId());
        var firstVotePage = quorum.votesPage(
            owner, created.run().runId(), pending.approvalId(), 1, null);
        assertEquals("alice", firstVotePage.items().get(0).approverExternalUserId());
        assertNotNull(firstVotePage.nextCursor());
        var secondVotePage = quorum.votesPage(
            owner, created.run().runId(), pending.approvalId(), 1,
            firstVotePage.nextCursor());
        assertEquals("bob", secondVotePage.items().get(0).approverExternalUserId());
        assertNull(secondVotePage.nextCursor());
        assertEquals(PlatformException.Code.INVALID_REQUEST, assertThrows(
            PlatformException.class,
            () -> quorum.votesPage(owner, created.run().runId(), pending.approvalId(), 1,
                "not-a-cursor")).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST, assertThrows(
            PlatformException.class,
            () -> quorum.votes(owner, created.run().runId(), pending.approvalId(), 0)).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST, assertThrows(
            PlatformException.class,
            () -> quorum.votes(owner, created.run().runId(), pending.approvalId(), 201)).code());
        Principal otherTenant = new Principal(
            "tenant-b", "workspace-1", "bob", "agent-1", "embed",
            Instant.now().plusSeconds(60), Set.of("approver"));
        PlatformException denied = assertThrows(PlatformException.class,
            () -> quorum.votes(otherTenant, created.run().runId(), pending.approvalId()));
        assertEquals(PlatformException.Code.NOT_FOUND, denied.code());
    }

    @Test
    void decisionReasonIsTrimmedPersistedAndBounded() throws Exception {
        CreatedRun created = runningRun();
        Future<ToolApproval> waiting = executor.submit(
            () -> service.requestApproval(created.invocation()));
        ToolApproval pending = awaitPending(created.run().runId());

        PlatformException tooLong = assertThrows(PlatformException.class,
            () -> service.decide(
                created.run().runId(), pending.approvalId(), true, "alice", "x".repeat(501)));
        assertEquals(PlatformException.Code.INVALID_REQUEST, tooLong.code());
        assertEquals(ToolApprovalStatus.PENDING,
            approvals.findById(pending.approvalId()).orElseThrow().status());
        assertNull(approvals.findById(pending.approvalId()).orElseThrow().decisionReason());

        ToolApproval approved = service.decide(
            created.run().runId(), pending.approvalId(), true, "alice", "  looks good  ");
        assertEquals(ToolApprovalStatus.APPROVED, approved.status());
        assertEquals("looks good", approved.decisionReason());
        assertEquals("looks good", waiting.get(2, TimeUnit.SECONDS).decisionReason());
    }

    @Test
    void rejectionIsFinalAndIdempotentButOppositeDecisionIsAConflict() throws Exception {
        CreatedRun created = runningRun();
        Future<ToolApproval> waiting = executor.submit(
            () -> service.requestApproval(created.invocation()));
        ToolApproval pending = awaitPending(created.run().runId());

        ToolApproval rejected = service.decide(
            created.run().runId(), pending.approvalId(), false, "alice");
        ToolApproval repeated = service.decide(
            created.run().runId(), pending.approvalId(), false, "alice");

        assertEquals(ToolApprovalStatus.REJECTED, rejected.status());
        assertEquals(rejected, repeated);
        assertEquals(ToolApprovalStatus.REJECTED, waiting.get(2, TimeUnit.SECONDS).status());
        PlatformException opposite = assertThrows(PlatformException.class,
            () -> service.decide(created.run().runId(), pending.approvalId(), true, "alice"));
        assertEquals(PlatformException.Code.CONFLICT, opposite.code());
    }

    @Test
    void expiryAndRunCancellationReleaseTheWaitingWorkerWithoutApproval() throws Exception {
        CreatedRun expiredRun = runningRun();
        ToolApprovalService shortWait = new ToolApprovalService(
            runs, approvals, Clock.systemUTC(), Duration.ofMillis(60), Duration.ofMillis(10));
        ToolApproval expired = shortWait.requestApproval(expiredRun.invocation());

        assertEquals(ToolApprovalStatus.EXPIRED, expired.status());

        CreatedRun cancelledRun = runningRun();
        Future<ToolApproval> waiting = executor.submit(
            () -> service.requestApproval(cancelledRun.invocation()));
        ToolApproval pending = awaitPending(cancelledRun.run().runId());
        runs.cancel(cancelledRun.run().runId(), Instant.now());

        ToolApproval cancelled = waiting.get(2, TimeUnit.SECONDS);
        assertEquals(ToolApprovalStatus.CANCELLED, cancelled.status());
        PlatformException lateDecision = assertThrows(PlatformException.class,
            () -> service.decide(
                cancelledRun.run().runId(), pending.approvalId(), true, "alice"));
        assertEquals(PlatformException.Code.CONFLICT, lateDecision.code());
    }

    @Test
    void noApprovalIsCreatedAfterTheRunIsCancelled() {
        CreatedRun created = runningRun();
        runs.cancel(created.run().runId(), Instant.now());

        PlatformException error = assertThrows(
            PlatformException.class, () -> service.requestApproval(created.invocation()));

        assertEquals(PlatformException.Code.CONFLICT, error.code());
        assertTrue(service.list(created.run().runId()).isEmpty());
    }

    @Test
    void approverPendingQueueIsScopedToOtherUsersRunningRequestsAndHonorsLimit() {
        CreatedRun aliceRun = runningRun();
        Instant now = Instant.now();
        approvals.createPending(new ToolApproval(
            "apr_queue_a1", aliceRun.run().runId(), "call_a1", "create_refund",
            Map.of("orderId", "o-1"), ToolApprovalStatus.PENDING, now, null, null, null, null), now);
        CreatedRun bobRun = runningRunFor("bob");
        approvals.createPending(new ToolApproval(
            "apr_queue_b1", bobRun.run().runId(), "call_b1", "create_refund",
            Map.of("orderId", "o-2"), ToolApprovalStatus.PENDING, now.plusMillis(1), null, null, null, null),
            now.plusMillis(1));
        approvals.createPending(new ToolApproval(
            "apr_queue_a2", aliceRun.run().runId(), "call_a2", "create_refund",
            Map.of("orderId", "o-3"), ToolApprovalStatus.PENDING, now.plusMillis(2), null, null, null, null),
            now.plusMillis(2));

        Principal bobApprover = new Principal(
            "tenant-a", "workspace-1", "bob", "agent-1", "embed",
            now.plusSeconds(60), Set.of("approver"));
        Principal aliceWithoutRole = new Principal(
            "tenant-a", "workspace-1", "alice", "agent-1", "embed",
            now.plusSeconds(60), Set.of());

        List<ToolApproval> queue = service.pendingForApprover(bobApprover, (Integer) null);
        assertEquals(
            List.of("apr_queue_a1", "apr_queue_a2"),
            queue.stream().map(ToolApproval::approvalId).toList());
        assertEquals(
            List.of("apr_queue_a1"),
            service.pendingForApprover(bobApprover, 1).stream()
                .map(ToolApproval::approvalId).toList());

        PlatformException forbidden = assertThrows(PlatformException.class,
            () -> service.pendingForApprover(aliceWithoutRole, (Integer) null));
        assertEquals(PlatformException.Code.FORBIDDEN, forbidden.code());
        PlatformException invalid = assertThrows(PlatformException.class,
            () -> service.pendingForApprover(bobApprover, 0));
        assertEquals(PlatformException.Code.INVALID_REQUEST, invalid.code());
        assertThrows(PlatformException.class,
            () -> service.pendingForApprover(bobApprover, 201));
    }

    @Test
    void approverPendingQueueFiltersAndUsesKeysetCursorPagination() {
        CreatedRun aliceRun = runningRunFor("alice");
        CreatedRun carolRun = runningRunFor("carol");
        Instant base = Clock.systemUTC().instant().truncatedTo(ChronoUnit.MILLIS);
        createPending("apr_q_a1", aliceRun.run().runId(), "call_a1", "create_refund", base);
        createPending("apr_q_a2", aliceRun.run().runId(), "call_a2", "create_note", base);
        createPending("apr_q_c1", carolRun.run().runId(), "call_c1", "create_refund", base);
        createPending("apr_q_c2", carolRun.run().runId(), "call_c2", "create_refund",
            base.plusMillis(1));
        Principal bobApprover = new Principal(
            "tenant-a", "workspace-1", "bob", "agent-1", "embed",
            base.plusSeconds(60), Set.of("approver"));

        PendingApprovalPage first = service.pendingForApprover(
            bobApprover, new PendingApprovalQuery(null, null, null, 2));
        assertEquals(List.of("apr_q_a1", "apr_q_a2"), pendingIds(first));
        PendingApprovalCursor after = PendingApprovalCursor.decode(first.nextCursor());
        assertEquals(base, after.createdAt());
        assertEquals("apr_q_a2", after.approvalId());

        PendingApprovalPage second = service.pendingForApprover(
            bobApprover, new PendingApprovalQuery(null, null, first.nextCursor(), 2));
        assertEquals(List.of("apr_q_c1", "apr_q_c2"), pendingIds(second));
        assertNull(second.nextCursor());

        assertEquals(List.of("apr_q_a1", "apr_q_c1", "apr_q_c2"),
            pendingIds(service.pendingForApprover(bobApprover,
                new PendingApprovalQuery("create_refund", null, null, 20))));
        assertEquals(List.of("apr_q_c1", "apr_q_c2"),
            pendingIds(service.pendingForApprover(bobApprover,
                new PendingApprovalQuery(null, "carol", null, 20))));
        assertEquals(List.of("apr_q_c1", "apr_q_c2"),
            pendingIds(service.pendingForApprover(bobApprover,
                new PendingApprovalQuery("create_refund", "carol", null, 20))));
        assertEquals(List.of(),
            pendingIds(service.pendingForApprover(bobApprover,
                new PendingApprovalQuery("missing_tool", null, null, 20))));

        Principal otherTenant = new Principal(
            "tenant-b", "workspace-1", "bob", "agent-1", "embed",
            base.plusSeconds(60), Set.of("approver"));
        assertEquals(List.of(), pendingIds(service.pendingForApprover(
            otherTenant, new PendingApprovalQuery(null, null, null, 20))));

        Principal aliceWithoutRole = new Principal(
            "tenant-a", "workspace-1", "alice", "agent-1", "embed",
            base.plusSeconds(60), Set.of());
        assertEquals(PlatformException.Code.FORBIDDEN, assertThrows(PlatformException.class,
            () -> service.pendingForApprover(aliceWithoutRole,
                new PendingApprovalQuery(null, null, null, 20))).code());
        for (PendingApprovalQuery invalid : List.of(
            new PendingApprovalQuery(null, null, null, 0),
            new PendingApprovalQuery(null, null, null, 201),
            new PendingApprovalQuery(" ", null, null, 20),
            new PendingApprovalQuery("t".repeat(129), null, null, 20),
            new PendingApprovalQuery(null, "u".repeat(129), null, 20),
            new PendingApprovalQuery(null, null, "not-a-cursor", 20),
            new PendingApprovalQuery(null, null, "x".repeat(513), 20)
        )) {
            assertEquals(PlatformException.Code.INVALID_REQUEST,
                assertThrows(PlatformException.class,
                    () -> service.pendingForApprover(bobApprover, invalid)).code());
        }
    }

    private void createPending(
        String approvalId,
        String runId,
        String callId,
        String toolName,
        Instant createdAt
    ) {
        approvals.createPending(new ToolApproval(
            approvalId, runId, callId, toolName, Map.of("orderId", "o-1"),
            ToolApprovalStatus.PENDING, createdAt, null, null, null, null), createdAt);
    }

    private static List<String> pendingIds(PendingApprovalPage page) {
        return page.items().stream().map(ToolApproval::approvalId).toList();
    }

    private ToolApproval awaitPending(String runId) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            for (ToolApproval approval : service.list(runId)) {
                if (approval.status() == ToolApprovalStatus.PENDING) {
                    return approval;
                }
            }
            Thread.sleep(5);
        }
        throw new AssertionError("approval request did not become pending");
    }

    private CreatedRun runningRun() {
        return runningRunFor("alice");
    }

    private CreatedRun runningRunFor(String user) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        Instant now = Clock.systemUTC().instant();
        String sessionId = "sess_" + suffix;
        sessions.create(new AgentSession(
            sessionId, "tenant-a", "workspace-1", user, "agent-1",
            "approval", Map.of(), now, now));
        AgentRun queued = new AgentRun(
            "run_" + suffix, sessionId, "tenant-a", "workspace-1", user, "agent-1",
            "create refund", RunStatus.QUEUED, null, null, now, null);
        runs.create(queued, null);
        AgentRun running = runs.markRunning(
            queued.runId(), "approval-worker", now, now.plusSeconds(60));
        ToolInvocation invocation = new ToolInvocation(
            "call_" + suffix,
            "create_refund",
            Map.of("orderId", "o-1", "amount", 42),
            new ToolInvocationContext(
                running.runId(), sessionId, "tenant-a", "workspace-1", user, "agent-1")
        );
        return new CreatedRun(running, invocation);
    }

    private record CreatedRun(AgentRun run, ToolInvocation invocation) {
    }
}
