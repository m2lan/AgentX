package com.agentx.platform.persistence.jdbc;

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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JdbcRunStoreListBySessionTest {

    @Test
    void listsSessionRunsInStableDescendingKeysetOrder() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:run_list_"
            + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new JdbcSchemaMigrator(
            dataSource, jdbc,
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)),
            Clock.systemUTC()).migrate();
        JsonMapper json = JsonMapper.builder().build();
        JdbcSessionRepository sessions = new JdbcSessionRepository(jdbc, json);
        TransactionTemplate transactions = new TransactionTemplate(
            new DataSourceTransactionManager(dataSource));
        JdbcRunStore runs = new JdbcRunStore(jdbc, transactions, json);
        Instant base = Instant.parse("2026-12-26T00:00:00Z");
        addSession(sessions, "sess_a", base);
        addSession(sessions, "sess_b", base);
        addRun(runs, "run_a", "sess_a", base);
        addRun(runs, "run_b", "sess_a", base.plusSeconds(1), RunStatus.SUCCEEDED);
        addRun(runs, "run_c", "sess_a", base.plusSeconds(2), RunStatus.FAILED);
        addRun(runs, "run_d", "sess_b", base.plusSeconds(3));

        List<AgentRun> first = runs.listBySession("sess_a", null, null, 2);
        assertEquals(List.of("run_c", "run_b"),
            first.stream().map(AgentRun::runId).toList());
        List<AgentRun> second = runs.listBySession(
            "sess_a", first.get(1).createdAt(), first.get(1).runId(), 2);
        assertEquals(List.of("run_a"),
            second.stream().map(AgentRun::runId).toList());
        assertEquals(List.of("run_d"),
            runs.listBySession("sess_b", null, null, 10).stream()
                .map(AgentRun::runId).toList());
        assertEquals(List.of("run_c"),
            runs.listBySession("sess_a", null, null, 10, RunStatus.FAILED).stream()
                .map(AgentRun::runId).toList());
        assertEquals(List.of("run_b"),
            runs.listBySession("sess_a", null, null, 10, RunStatus.SUCCEEDED).stream()
                .map(AgentRun::runId).toList());
        assertEquals(List.of("run_a"),
            runs.listBySession("sess_a", null, null, 10, RunStatus.QUEUED).stream()
                .map(AgentRun::runId).toList());
        addRun(runs, "run_e", "sess_a", base.plusSeconds(4), RunStatus.SUCCEEDED);
        List<AgentRun> succeededFirst = runs.listBySession(
            "sess_a", null, null, 1, RunStatus.SUCCEEDED);
        assertEquals(List.of("run_e"),
            succeededFirst.stream().map(AgentRun::runId).toList());
        List<AgentRun> succeededSecond = runs.listBySession(
            "sess_a",
            succeededFirst.get(0).createdAt(),
            succeededFirst.get(0).runId(),
            1,
            RunStatus.SUCCEEDED);
        assertEquals(List.of("run_b"),
            succeededSecond.stream().map(AgentRun::runId).toList());
        List<AgentRun> recentSucceeded = runs.listBySession(
            "sess_a", null, null, 10, RunStatus.SUCCEEDED, base.plusSeconds(2));
        assertEquals(List.of("run_e"),
            recentSucceeded.stream().map(AgentRun::runId).toList());
        runs.create(new AgentRun(
            "run_bob", "sess_b", "tenant-a", "workspace-1", "bob", "agent-1",
            "secret", RunStatus.QUEUED, null, null, base.plusSeconds(5), null));
        List<AgentRun> ownedFirst = runs.listOwned(
            "tenant-a", "workspace-1", "alice", "agent-1",
            null, null, 2, null, null, null);
        assertEquals(List.of("run_e", "run_d"),
            ownedFirst.stream().map(AgentRun::runId).toList());
        List<AgentRun> ownedSecond = runs.listOwned(
            "tenant-a", "workspace-1", "alice", "agent-1",
            ownedFirst.get(1).createdAt(), ownedFirst.get(1).runId(),
            2, null, null, null);
        assertEquals(List.of("run_c", "run_b"),
            ownedSecond.stream().map(AgentRun::runId).toList());
        List<AgentRun> ownedThird = runs.listOwned(
            "tenant-a", "workspace-1", "alice", "agent-1",
            ownedSecond.get(1).createdAt(), ownedSecond.get(1).runId(),
            2, null, null, null);
        assertEquals(List.of("run_a"),
            ownedThird.stream().map(AgentRun::runId).toList());
        assertEquals(List.of("run_e"), runs.listOwned(
            "tenant-a", "workspace-1", "alice", "agent-1",
            null, null, 10, RunStatus.SUCCEEDED,
            base.plusSeconds(2), base.plusSeconds(20)).stream()
            .map(AgentRun::runId).toList());
        assertEquals(List.of(), runs.listOwned(
            "tenant-a", "workspace-1", "nobody", "agent-1",
            null, null, 10, null, null, null));
        assertEquals(List.of(), runs.listBySession(
            "sess_a", null, null, 10, null, base.plusSeconds(10)).stream()
            .map(AgentRun::runId).toList());
    }

    private static void addSession(
        JdbcSessionRepository sessions, String sessionId, Instant createdAt
    ) {
        sessions.create(new AgentSession(
            sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "title", Map.of(), createdAt, createdAt));
    }

    private static void addRun(
        JdbcRunStore runs, String runId, String sessionId, Instant createdAt
    ) {
        addRun(runs, runId, sessionId, createdAt, RunStatus.QUEUED);
    }

    private static void addRun(
        JdbcRunStore runs,
        String runId,
        String sessionId,
        Instant createdAt,
        RunStatus status
    ) {
        runs.create(new AgentRun(
            runId, sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", RunStatus.QUEUED, null, null, createdAt, null));
        if (status == RunStatus.QUEUED) {
            return;
        }
        runs.markRunning(runId, "test-worker", createdAt, createdAt.plusSeconds(60));
        if (status == RunStatus.SUCCEEDED) {
            runs.succeed(runId, "test-worker", "ok", createdAt.plusSeconds(1));
        } else if (status == RunStatus.FAILED) {
            runs.fail(runId, "test-worker", null, "failed", createdAt.plusSeconds(1));
        } else {
            throw new IllegalArgumentException("unsupported test status " + status);
        }
    }
}
