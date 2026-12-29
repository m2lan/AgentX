package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.AgentSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.PGConnection;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real PostgreSQL proof that the notifier is transactional (delivered on
 * commit, absent on rollback) and transfers only the run id on the
 * {@code agentx_run_event} channel. Gated like the other PG suites.
 */
@EnabledIfEnvironmentVariable(named = "AGENTX_PG_TEST_URL", matches = ".+")
class PostgresRunEventNotifierTest {

    private PGSimpleDataSource dataSource;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;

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
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
    }

    @Test
    void notificationIsCommitBoundAndCarriesOnlyRunId() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        JdbcPgRunEventNotifier notifier = new JdbcPgRunEventNotifier(dataSource);
        JdbcRunStore runs = new JdbcRunStore(jdbc, transactions, json, notifier);
        Instant now = Instant.parse("2026-12-29T00:00:00Z");
        new JdbcSessionRepository(jdbc, json).create(new AgentSession(
            "sess_pg_notify", "tenant-pg", "workspace-1", "alice", "agent-1",
            "notify", Map.of(), now, now));
        String runId = "run_pg_notify_" + UUID.randomUUID().toString().replace("-", "");
        runs.create(new AgentRun(
            runId, "sess_pg_notify", "tenant-pg", "workspace-1", "alice", "agent-1",
            "sensitive prompt", RunStatus.QUEUED, null, null, now, null), null);

        try (Connection listener = dataSource.getConnection()) {
            listener.setAutoCommit(true);
            try (Statement statement = listener.createStatement()) {
                statement.execute("LISTEN " + JdbcPgRunEventNotifier.CHANNEL);
            }
            PGConnection pg = listener.unwrap(PGConnection.class);

            // markRunning commits a state transition and its run.started event
            // with the NOTIFY in the same transaction.
            runs.markRunning(runId, "worker-pg", now.plusSeconds(1), now.plusSeconds(60));
            List<Object> notifications = awaitNotifications(pg, 1, 5_000L);
            assertEquals(1, notifications.size(),
                "one event transaction must produce one notification");
            assertEquals("agentx_run_event", nameOf(notifications.get(0)));
            assertEquals(runId, parameterOf(notifications.get(0)),
                "payload is exactly the run id, never event text or delta");

            // The same NOTIFY inside a rolled-back transaction must not be
            // delivered, and the event row must not persist either.
            transactions.executeWithoutResult(status -> {
                jdbc.update(
                    "INSERT INTO agentx_run_event "
                        + "(run_id, sequence, type, occurred_at, text) VALUES (?, ?, ?, ?, ?)",
                    runId, 999L, "test.rollback", JdbcValues.timestamp(now), "rollback text");
                notifier.runEventAppended(runId);
                status.setRollbackOnly();
            });
            assertEquals(0, notifications(pg, 800L).size(),
                "rolled-back event transactions must not notify");
            assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM agentx_run_event WHERE type = 'test.rollback'",
                Integer.class));
        }
    }

    private static List<Object> awaitNotifications(
        PGConnection pg, int minimum, long timeoutMillis
    ) throws Exception {
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        List<Object> all = new ArrayList<>();
        while (System.nanoTime() < deadline) {
            all.addAll(notifications(pg, 250L));
            if (all.size() >= minimum) {
                return all;
            }
        }
        return all;
    }

    private static List<Object> notifications(PGConnection pg, long waitMillis) throws Exception {
        Method getNotifications = pg.getClass().getMethod("getNotifications", int.class);
        Object result = getNotifications.invoke(pg, (int) waitMillis);
        List<Object> received = new ArrayList<>();
        if (result instanceof Object[] array) {
            for (Object notification : array) {
                if (notification != null) {
                    received.add(notification);
                }
            }
        }
        return received;
    }

    private static String parameterOf(Object notification) throws Exception {
        return (String) notification.getClass().getMethod("getParameter").invoke(notification);
    }

    private static String nameOf(Object notification) throws Exception {
        return (String) notification.getClass().getMethod("getName").invoke(notification);
    }
}
