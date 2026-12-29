package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.tool.ToolFailureKind;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcWriteExecutionStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");

    @Test
    void h2ConcurrentBeginAllowsExactlyOneExecutionForOneApproval() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:execution_race_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcWriteExecutionStore store = new JdbcWriteExecutionStore(jdbc, transactions);
        String approvalId = "apr_race";
        int callers = 12;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                String executionId = "wxe_race_" + i;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return store.begin(pending(executionId, approvalId), NOW);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int winners = 0;
            for (Future<Boolean> result : results) {
                if (result.get(20, TimeUnit.SECONDS)) {
                    winners++;
                }
            }
            assertEquals(1, winners);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, (int) jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_write_execution WHERE approval_id = ?",
            Integer.class, approvalId));
        WriteExecutionRecord row = store.findByApprovalId(approvalId).orElseThrow();
        assertEquals(WriteExecutionStatus.EXECUTING, row.status());
        assertEquals(1, row.attemptCount());
        assertFalse(store.claimForExecution(row.executionId(), NOW.plusSeconds(1)));
        assertEquals(1, store.findByApprovalId(approvalId).orElseThrow().attemptCount());
    }

    @Test
    void h2ConditionsRejectIllegalTransitionsAndKeepUnknownOutcomeTerminal() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:execution_state_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcWriteExecutionStore store = new JdbcWriteExecutionStore(jdbc, transactions);
        String approvalId = "apr_state";
        assertTrue(store.begin(pending("wxe_state", approvalId), NOW));
        assertFalse(store.begin(pending("wxe_other", approvalId), NOW));
        PlatformException duplicate = assertThrows(PlatformException.class,
            () -> store.createPending(pending("wxe_duplicate", approvalId), NOW));
        assertEquals(PlatformException.Code.CONFLICT, duplicate.code());

        WriteExecutionRecord unknown = store.finish(
            "wxe_state", WriteExecutionStatus.UNKNOWN_OUTCOME, null,
            ToolFailureKind.TIMEOUT, NOW.plusSeconds(2));
        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, unknown.status());
        assertEquals(ToolFailureKind.TIMEOUT, unknown.failureClass());
        WriteExecutionRecord lateFailure = store.finish(
            "wxe_state", WriteExecutionStatus.FAILED, null,
            ToolFailureKind.DEFINITIVE, NOW.plusSeconds(3));
        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, lateFailure.status());
        assertEquals(NOW.plusSeconds(2), lateFailure.finishedAt());
        assertFalse(store.claimForExecution("wxe_state", NOW.plusSeconds(4)));

        WriteExecutionRecord resolved = store.resolve(
            "wxe_state", WriteExecutionStatus.RESOLVED_SUCCEEDED,
            "auditor-one", "verified by upstream order reference", NOW.plusSeconds(5));
        assertEquals(WriteExecutionStatus.RESOLVED_SUCCEEDED, resolved.status());
        assertEquals("auditor-one", resolved.resolvedBy());
        WriteExecutionRecord opposite = store.resolve(
            "wxe_state", WriteExecutionStatus.RESOLVED_FAILED,
            "auditor-two", "must not overwrite", NOW.plusSeconds(6));
        assertEquals(WriteExecutionStatus.RESOLVED_SUCCEEDED, opposite.status());
        assertEquals("auditor-one", opposite.resolvedBy());
    }

    @Test
    void sqliteRestartPreservesExecutingAndUnknownOutcomeRows(@TempDir Path directory) {
        String url = "jdbc:sqlite:" + directory.resolve("execution.db").toAbsolutePath()
            .toString().replace('\\', '/');
        DriverManagerDataSource firstDataSource = new DriverManagerDataSource(url);
        JdbcTemplate firstJdbc = new JdbcTemplate(firstDataSource);
        TransactionTemplate firstTransactions = new TransactionTemplate(
            new DataSourceTransactionManager(firstDataSource));
        new JdbcSchemaMigrator(
            firstDataSource, firstJdbc, firstTransactions, Clock.systemUTC()).migrate();
        JdbcWriteExecutionStore first = new JdbcWriteExecutionStore(firstJdbc, firstTransactions);
        assertTrue(first.begin(pending("wxe_restart", "apr_restart"), NOW));

        // Simulate a service restart: a fresh DataSource/store sees the row that
        // survived while the process was stopped mid-execution.
        DriverManagerDataSource secondDataSource = new DriverManagerDataSource(url);
        JdbcTemplate secondJdbc = new JdbcTemplate(secondDataSource);
        TransactionTemplate secondTransactions = new TransactionTemplate(
            new DataSourceTransactionManager(secondDataSource));
        JdbcWriteExecutionStore restarted = new JdbcWriteExecutionStore(
            secondJdbc, secondTransactions);
        WriteExecutionRecord executing = restarted.findById("wxe_restart").orElseThrow();
        assertEquals(WriteExecutionStatus.EXECUTING, executing.status());
        assertEquals(1, executing.attemptCount());
        assertFalse(restarted.begin(pending("wxe_again", "apr_restart"), NOW));

        WriteExecutionRecord unknown = restarted.finish(
            "wxe_restart", WriteExecutionStatus.UNKNOWN_OUTCOME, null,
            ToolFailureKind.INVALID_RESPONSE, NOW.plusSeconds(10));
        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, unknown.status());
        assertNotNull(unknown.failureClass());

        DriverManagerDataSource thirdDataSource = new DriverManagerDataSource(url);
        JdbcTemplate thirdJdbc = new JdbcTemplate(thirdDataSource);
        TransactionTemplate thirdTransactions = new TransactionTemplate(
            new DataSourceTransactionManager(thirdDataSource));
        JdbcWriteExecutionStore afterSecondRestart = new JdbcWriteExecutionStore(
            thirdJdbc, thirdTransactions);
        WriteExecutionRecord persisted =
            afterSecondRestart.findByApprovalId("apr_restart").orElseThrow();
        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, persisted.status());
        assertEquals(ToolFailureKind.INVALID_RESPONSE, persisted.failureClass());

        Integer forbiddenColumns = thirdJdbc.queryForObject(
            """
                SELECT COUNT(*) FROM pragma_table_info('agentx_write_execution')
                WHERE name IN ('arguments', 'arguments_json', 'headers', 'api_key',
                               'credential', 'response_body', 'request_body')
                """,
            Integer.class);
        assertEquals(0, forbiddenColumns);
    }

    private static WriteExecutionRecord pending(String executionId, String approvalId) {
        return WriteExecutionRecord.pending(
            executionId, approvalId, "run_1", "call_1", "create_refund",
            "tenant-a", "workspace-1", "agent-1", "alice", NOW);
    }
}
