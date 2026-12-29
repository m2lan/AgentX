package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.agent.AgentDraft;
import com.agentx.platform.core.agent.AgentRecord;
import com.agentx.platform.core.agent.AgentVersion;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.policy.ConnectorAccessPolicyDefinition;
import com.agentx.platform.core.policy.ConnectorAccessPolicyVersion;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeBaseStatus;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeText;
import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real PostgreSQL acceptance suite. Enabled only when AGENTX_PG_TEST_URL is
 * set (see scripts/verify-postgres.ps1); never runs against SQLite or H2 in
 * place of PostgreSQL.
 */
@EnabledIfEnvironmentVariable(named = "AGENTX_PG_TEST_URL", matches = ".+")
class PostgresJdbcAcceptanceTest {

    private PGSimpleDataSource dataSource;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private RunStore runs;
    private JdbcSessionRepository sessions;
    private ToolApprovalStore approvals;

    @BeforeEach
    void setUp() {
        dataSource = new PGSimpleDataSource();
        dataSource.setUrl(System.getenv("AGENTX_PG_TEST_URL"));
        dataSource.setUser(System.getenv("AGENTX_PG_TEST_USER"));
        dataSource.setPassword(System.getenv("AGENTX_PG_TEST_PASSWORD"));
        jdbc = new JdbcTemplate(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        jdbc.execute("DROP SCHEMA IF EXISTS public CASCADE");
        jdbc.execute("CREATE SCHEMA public");

        JsonMapper json = JsonMapper.builder().build();
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        runs = new JdbcRunStore(jdbc, transactions, json);
        sessions = new JdbcSessionRepository(jdbc, json);
        approvals = new JdbcToolApprovalStore(jdbc, transactions, json);
    }

    @Test
    void migrationsRunCleanlyAndConcurrentMigratorsSerializeOnPostgres() throws Exception {
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version());
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_schema_version WHERE locked_by IS NOT NULL", Integer.class));
        for (String table : List.of(
            "agentx_session", "agentx_run", "agentx_run_event",
            "agentx_run_idempotency", "agentx_tool_approval", "agentx_write_execution",
            "agentx_approval_checkpoint", "agentx_console_session",
            "agentx_console_admin_audit", "agentx_console_login_rate_limit",
            "agentx_delivery_status", "agentx_connector_access_policy",
            "agentx_connector_access_policy_version",
            "agentx_knowledge_base", "agentx_knowledge_document",
            "agentx_knowledge_chunk", "agentx_knowledge_base_role",
            "agentx_knowledge_chunk_index")) {
            assertTrue(tableExists(table), "missing table on PostgreSQL: " + table);
        }

        // Reset to a v0.3 schema with data and verify in-place upgrade to V4.
        jdbc.execute("DROP SCHEMA public CASCADE");
        jdbc.execute("CREATE SCHEMA public");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__durable_async_runs.sql"))
            .execute(dataSource);
        jdbc.update(
            """
                INSERT INTO agentx_session
                    (session_id, tenant_id, workspace_id, external_user_id, agent_id,
                     title, context_json, created_at, updated_at)
                VALUES ('sess_pg_legacy', 'tenant-a', 'workspace-1', 'alice', 'agent-1',
                        'legacy', '{}', 1, 1)
                """);
        jdbc.update(
            """
                INSERT INTO agentx_run
                    (run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
                     input_text, status, version, created_at)
                VALUES ('run_pg_legacy', 'sess_pg_legacy', 'tenant-a', 'workspace-1', 'alice', 'agent-1',
                        'hello', 'QUEUED', 0, 1)
                """);
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, migrator().migrate());
        assertEquals("QUEUED", jdbc.queryForObject(
            "SELECT status FROM agentx_run WHERE run_id = 'run_pg_legacy'", String.class));
        assertTrue(tableExists("agentx_tool_approval"));

        // Two replicas migrate an empty database at the same time.
        jdbc.execute("DROP SCHEMA public CASCADE");
        jdbc.execute("CREATE SCHEMA public");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return migrator().migrate();
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, future.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version());
        assertEquals(1, (long) jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_schema_version", Long.class));
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_schema_version WHERE locked_by IS NOT NULL", Integer.class));
    }

    @Test
    void concurrentAgentPublishOnPostgresCreatesOneImmutableVersion() throws Exception {
        JdbcAgentDefinitionStore store = new JdbcAgentDefinitionStore(
            jdbc, transactions, JsonMapper.builder().build());
        store.create(new AgentRecord(
            "tenant-pg", "workspace-1", "agent-pg",
            new AgentDraft("Support", "", "Prompt v1", "default", List.of(),
                1L, Instant.now(), "admin"),
            0L, null, 0L, Instant.now(), "admin"));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return store.publish(
                            "tenant-pg", "workspace-1", "agent-pg", 1,
                            Instant.now().plusSeconds(index), "publisher-" + index);
                    } catch (PlatformException error) {
                        return error;
                    }
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            int successes = 0;
            int conflicts = 0;
            for (Future<Object> future : futures) {
                Object result = future.get(30, TimeUnit.SECONDS);
                if (result instanceof AgentVersion) {
                    successes++;
                } else if (result instanceof PlatformException error
                    && error.code() == PlatformException.Code.CONFLICT) {
                    conflicts++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, conflicts);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, (long) jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_agent_version "
                + "WHERE tenant_id = 'tenant-pg' AND agent_id = 'agent-pg'", Long.class));
        AgentRecord record = store.find("tenant-pg", "workspace-1", "agent-pg").orElseThrow();
        assertEquals(1L, record.latestVersion());
        assertEquals(1L, record.publishedVersion());
        assertEquals("Prompt v1",
            store.findVersion("tenant-pg", "workspace-1", "agent-pg", 1)
                .orElseThrow().systemPrompt());
    }

    @Test
    void knowledgePrefilterAndApprovalExpiryBehaveOnPostgres() {
        Instant now = Instant.now();
        JdbcKnowledgeStore knowledge = new JdbcKnowledgeStore(
            jdbc, transactions, JsonMapper.builder().build());
        JdbcKnowledgeSearchIndex index = new JdbcKnowledgeSearchIndex(
            jdbc, transactions, JsonMapper.builder().build());
        knowledge.insertBase(new KnowledgeBase(
            "tenant-pg", "workspace-1", "kb_pg", "Orders", "Orders",
            KnowledgeBaseStatus.ACTIVE, KnowledgeChunkConfig.defaults(),
            List.of("employee"), "contract-embedding", 1,
            now, "admin", now, "admin"));
        byte[] raw = "alpha keyword".getBytes();
        knowledge.insertDocument(new KnowledgeDocument(
            "doc_pg", "tenant-pg", "workspace-1", "kb_pg", "orders.md",
            "text/markdown", raw.length, KnowledgeText.sha256Hex(raw), raw,
            DocumentStatus.READY, null, null, null, 1, now, now, now));
        KnowledgeChunk parent = new KnowledgeChunk(
            "chk_pg_parent", "tenant-pg", "workspace-1", "kb_pg", "doc_pg",
            null, 0, "Orders", "line:1-2", "parent context", 2, true,
            KnowledgeText.sha256Hex("parent context"), now, now);
        KnowledgeChunk child = new KnowledgeChunk(
            "chk_pg_child", "tenant-pg", "workspace-1", "kb_pg", "doc_pg",
            "chk_pg_parent", 1, "Orders", "line:1-2", "alpha keyword", 2, true,
            KnowledgeText.sha256Hex("alpha keyword"), now, now);
        knowledge.replaceChunks("doc_pg", List.of(parent, child));
        index.replaceDocumentIndex("doc_pg", List.of(new KnowledgeChunkIndexEntry(
            "chk_pg_child", "tenant-pg", "workspace-1", "kb_pg", "doc_pg", true,
            "contract-embedding", 8, new float[]{1, 0, 0, 0, 0, 0, 0, 0},
            2, Map.of("alpha", 1, "keyword", 1), child.contentSha256(), now)));
        KnowledgeSearchScope allowed = new KnowledgeSearchScope(
            "tenant-pg", "workspace-1", Set.of("employee"), Set.of("kb_pg"));
        assertEquals(1, index.findCandidates(
            allowed, "contract-embedding", 8, 100).size());
        assertEquals(0, index.findCandidates(
            new KnowledgeSearchScope(
                "tenant-pg", "workspace-1", Set.of("auditor"), Set.of("kb_pg")),
            "contract-embedding", 8, 100).size());
        jdbc.update("UPDATE agentx_knowledge_base SET status = 'ARCHIVED' WHERE kb_id = 'kb_pg'");
        assertEquals(0, index.findCandidates(
            allowed, "contract-embedding", 8, 100).size());

        String sessionId = "sess_pg_expiry";
        sessions.create(new AgentSession(
            sessionId, "tenant-pg", "workspace-1", "alice", "agent-pg",
            "expiry", Map.of(), now, now));
        String runId = "run_pg_expiry";
        runs.create(new AgentRun(
            runId, sessionId, "tenant-pg", "workspace-1", "alice", "agent-pg",
            "write", RunStatus.QUEUED, null, null, now, null), null);
        runs.markRunning(runId, "pg-worker", now, now.plusSeconds(60));
        approvals.createPending(new ToolApproval(
            "apr_pg_expire", runId, "call_pg_expire", "synthetic_write",
            Map.of("note", "synthetic"), ToolApprovalStatus.PENDING,
            now, null, null, null, null), now);
        approvals.createPending(new ToolApproval(
            "apr_pg_approved", runId, "call_pg_approved", "synthetic_write",
            Map.of("note", "synthetic"), ToolApprovalStatus.PENDING,
            now, null, null, null, null), now);
        approvals.decide("apr_pg_approved", ToolApprovalStatus.APPROVED,
            "carol", now.plusSeconds(1));
        assertEquals(1, approvals.expirePendingBefore(
            now.plusSeconds(5), now.plusSeconds(6), 100).size());
        assertEquals(ToolApprovalStatus.EXPIRED,
            approvals.findById("apr_pg_expire").orElseThrow().status());
        assertEquals(ToolApprovalStatus.APPROVED,
            approvals.findById("apr_pg_approved").orElseThrow().status());
        assertEquals(1, (long) jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_run_event WHERE run_id = ? "
                + "AND type = 'approval.decided' AND data_json LIKE '%\"expired\"%'",
            Long.class, runId));
    }

    @Test
    void concurrentPolicyPublishOnPostgresCreatesOnlyOneVersion() throws Exception {
        JdbcConnectorAccessPolicyStore policies = new JdbcConnectorAccessPolicyStore(
            jdbc, transactions, JsonMapper.builder().build());
        policies.updateDraft(
            "tenant-pg", "workspace-1", 0,
            ConnectorAccessPolicyDefinition.allowAll(), Instant.now(), "admin");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return policies.publish(
                            "tenant-pg", "workspace-1", 1, Instant.now(), "publisher");
                    } catch (PlatformException error) {
                        return error;
                    }
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            int successes = 0;
            int conflicts = 0;
            for (Future<Object> future : futures) {
                Object value = future.get(30, TimeUnit.SECONDS);
                if (value instanceof ConnectorAccessPolicyVersion) {
                    successes++;
                } else if (value instanceof PlatformException error
                    && error.code() == PlatformException.Code.CONFLICT) {
                    conflicts++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, conflicts);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, policies.versions("tenant-pg", "workspace-1").size());
        assertEquals(1, policies.findState("tenant-pg", "workspace-1")
            .orElseThrow().latestVersion());
    }

    @Test
    void concurrentWriteExecutionClaimOnPostgresAllowsOnlyOneExecution() throws Exception {
        JdbcWriteExecutionStore executions = new JdbcWriteExecutionStore(jdbc, transactions);
        String approvalId = "apr_pg_execution";
        int callers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                String executionId = "wxe_pg_" + i;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    Instant now = Instant.now();
                    return executions.begin(new WriteExecutionRecord(
                        executionId, approvalId, "run_pg_execution", "call_pg",
                        "create_refund", "tenant-a", "workspace-1", "agent-1", "alice",
                        WriteExecutionStatus.PENDING_EXECUTION, approvalId,
                        null, null, 0, now, now, null, null, null, null), now);
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            int winners = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, TimeUnit.SECONDS)) {
                    winners++;
                }
            }
            assertEquals(1, winners);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, (long) jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_write_execution WHERE approval_id = ?",
            Long.class, approvalId));
        WriteExecutionRecord row = executions.findByApprovalId(approvalId).orElseThrow();
        assertEquals(WriteExecutionStatus.EXECUTING, row.status());
        assertEquals(1, row.attemptCount());
        WriteExecutionRecord unknown = executions.finish(
            row.executionId(), WriteExecutionStatus.UNKNOWN_OUTCOME, null,
            ToolFailureKind.TIMEOUT, Instant.now());
        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, unknown.status());
        assertFalse(executions.claimForExecution(row.executionId(), Instant.now()));
        assertEquals(1, executions.findByApprovalId(approvalId).orElseThrow().attemptCount());
    }

    @Test
    void concurrentClaimLeaseFencingAndEventSequencesHoldOnPostgres() throws Exception {
        String sessionId = createSession("claim-race");
        int runCount = 32;
        List<String> runIds = new ArrayList<>();
        for (int i = 0; i < runCount; i++) {
            String id = "run_pg_" + i + "_" + UUID.randomUUID().toString().substring(0, 6);
            runs.create(queuedRun(id, sessionId), "key-" + i);
            runIds.add(id);
        }
        // Concurrent duplicate idempotent creates return the same run without extra events.
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<RunCreationResult>> claims = new ArrayList<>();
            CountDownLatch start = new CountDownLatch(1);
            for (int worker = 0; worker < 8; worker++) {
                String workerId = "pg-worker-" + worker;
                claims.add(pool.submit(() -> {
                    start.await();
                    int won = 0;
                    for (String runId : runIds) {
                        try {
                            runs.markRunning(runId, workerId,
                                Instant.now(), Instant.now().plusSeconds(60));
                            won++;
                        } catch (PlatformException conflict) {
                            assertEquals(PlatformException.Code.CONFLICT, conflict.code());
                        }
                    }
                    return new RunCreationResult(workerId, won);
                }));
            }
            start.countDown();
            int totalWins = 0;
            for (Future<RunCreationResult> future : claims) {
                totalWins += future.get(20, TimeUnit.SECONDS).won();
            }
            assertEquals(runCount, totalWins);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, (long) jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_run WHERE attempts <> 1", Long.class));
        Integer duplicateStarts = jdbc.queryForObject(
            "SELECT COUNT(*) FROM (SELECT 1 FROM agentx_run_event WHERE type = 'run.started' "
                + "GROUP BY run_id HAVING COUNT(*) > 1) dup", Integer.class);
        assertEquals(0, duplicateStarts.intValue());

        // Lease fencing + concurrent sequence writers on one run.
        String hotRun = runIds.get(0);
        String owner = jdbc.queryForObject(
            "SELECT lease_owner FROM agentx_run WHERE run_id = ?", String.class, hotRun);
        assertNotNull(owner);
        String stranger = owner.equals("stranger") ? "other-worker" : "stranger";
        assertThrows(PlatformException.class, () -> runs.appendMessageDelta(
            hotRun, stranger, "nope", Instant.now()));
        assertThrows(PlatformException.class, () -> runs.appendToolEvent(
            hotRun, stranger, RunEventTypes.TOOL_CALL_STARTED, "c0", "t0", null, Instant.now()));
        assertThrows(PlatformException.class, () -> runs.succeed(
            hotRun, stranger, "nope", Instant.now()));

        String workerOwner = owner;
        ExecutorService writers = Executors.newFixedThreadPool(5);
        try {
            List<Future<?>> writes = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                writes.add(writers.submit(() -> {
                    for (int i = 0; i < 25; i++) {
                        runs.appendMessageDelta(hotRun, workerOwner, "d", Instant.now());
                        runs.appendToolEvent(hotRun, workerOwner, RunEventTypes.TOOL_CALL_COMPLETED,
                            "call-1", "http_read", null, Instant.now());
                    }
                    return null;
                }));
            }
            Future<?> approver = writers.submit(() -> {
                for (int a = 0; a < 5; a++) {
                    String id = "apr_pg_" + a;
                    approvals.createPending(new ToolApproval(
                        id, hotRun, "call-" + a, "http_write", Map.of("amount", 10 + a),
                        ToolApprovalStatus.PENDING, Instant.now(), null, null, null, null), Instant.now());
                    if (a % 2 == 0) {
                        approvals.decide(id, ToolApprovalStatus.APPROVED, "alice", Instant.now());
                    } else {
                        approvals.decide(id, ToolApprovalStatus.REJECTED, "alice", Instant.now());
                    }
                }
                return null;
            });
            writes.add(approver);
            for (Future<?> write : writes) {
                write.get(20, TimeUnit.SECONDS);
            }
        } finally {
            writers.shutdownNow();
        }

        List<RunEvent> events = runs.events(hotRun);
        for (int i = 0; i < events.size(); i++) {
            assertEquals(i + 1, events.get(i).sequence(),
                    "sequence must be contiguous and strictly ordered at index " + i);
        }
        // 1 queued + 1 started + 4*25*2 deltas/tool-events + 5 approval.requested + 5 approval.decided = 212
        assertEquals(212, events.size());
        assertFalse(events.stream().filter(e -> e.type().startsWith("approval."))
            .anyMatch(e -> e.data().containsKey("arguments")));
    }

    @Test
    void createPendingRacingRunCancellationNeverLeavesPendingApprovals() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int iteration = 0; iteration < 40; iteration++) {
                String sessionId = createSession("cancel-race-" + iteration);
                AgentRun queued = runs.create(queuedRun("run_cr_" + iteration, sessionId), null).run();
                runs.markRunning(queued.runId(), "worker-cr", Instant.now(), Instant.now().plusSeconds(60));
                String approvalId = "apr_cr_" + iteration;
                CountDownLatch start = new CountDownLatch(1);

                Future<?> create = pool.submit(() -> {
                    await(start);
                    try {
                        approvals.createPending(new ToolApproval(
                            approvalId, queued.runId(), "call_cr", "http_write",
                            Map.of("amount", 99), ToolApprovalStatus.PENDING,
                            Instant.now(), null, null, null, null), Instant.now());
                    } catch (PlatformException expected) {
                        assertEquals(PlatformException.Code.CONFLICT, expected.code());
                    }
                    return null;
                });
                Future<?> cancel = pool.submit(() -> {
                    await(start);
                    runs.cancel(queued.runId(), Instant.now());
                    return null;
                });
                start.countDown();
                create.get(5, TimeUnit.SECONDS);
                cancel.get(5, TimeUnit.SECONDS);

                assertEquals(RunStatus.CANCELLED, runs.findById(queued.runId()).orElseThrow().status());
                List<ToolApproval> rows = approvals.findByRun(queued.runId());
                assertTrue(rows.stream().noneMatch(r -> r.status() == ToolApprovalStatus.PENDING),
                    "PENDING approval survived run cancellation on PostgreSQL: " + rows);
                if (!rows.isEmpty()) {
                    assertEquals(ToolApprovalStatus.CANCELLED, rows.get(0).status());
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void consoleLoginRateLimiterIsSharedAcrossInstancesOnPostgres() {
        JdbcConsoleLoginRateLimiter first = new JdbcConsoleLoginRateLimiter(jdbc);
        JdbcConsoleLoginRateLimiter second = new JdbcConsoleLoginRateLimiter(jdbc);
        Instant now = Instant.now();
        for (int attempt = 1; attempt <= 5; attempt++) {
            JdbcConsoleLoginRateLimiter limiter = attempt % 2 == 1 ? first : second;
            assertTrue(limiter.tryRecordAttempt("admin", "Shared.Admin", now),
                "attempt " + attempt + " must be allowed");
        }
        assertFalse(second.tryRecordAttempt("admin", "shared.admin", now),
            "the sixth attempt must be limited on another instance");
        assertTrue(jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_console_login_rate_limit", Integer.class) == 1);
        String bucketKey = jdbc.queryForObject(
            "SELECT bucket_key FROM agentx_console_login_rate_limit", String.class);
        assertTrue(bucketKey.matches("[0-9a-f]{64}"));
        assertFalse(bucketKey.toLowerCase().contains("shared"));
        assertFalse(bucketKey.toLowerCase().contains("admin"));
        first.clear("admin", "shared.admin");
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_console_login_rate_limit", Integer.class));
        assertTrue(second.tryRecordAttempt("admin", "shared.admin", now));
    }

    private JdbcSchemaMigrator migrator() {
        return new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC());
    }

    private String createSession(String suffix) {
        String id = "sess_" + suffix.replaceAll("[^A-Za-z0-9]", "_") + "_"
            + UUID.randomUUID().toString().substring(0, 6);
        sessions.create(new AgentSession(id, "tenant-a", "workspace-1", "alice", "agent-1",
            "pg test", Map.of(), Instant.now(), Instant.now()));
        return id;
    }

    private static AgentRun queuedRun(String id, String sessionId) {
        Instant now = Instant.now();
        return new AgentRun(id, sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "hello pg", RunStatus.QUEUED, null, null, now, null);
    }

    private int version() {
        return jdbc.queryForObject("SELECT version FROM agentx_schema_version WHERE id = 1", Integer.class);
    }

    private boolean tableExists(String table) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name = ?",
            Integer.class, table);
        return count != null && count == 1;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private record RunCreationResult(String workerId, int won) {
    }
}
