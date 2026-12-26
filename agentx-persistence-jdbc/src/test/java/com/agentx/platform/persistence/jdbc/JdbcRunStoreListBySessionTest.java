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
        addRun(runs, "run_b", "sess_a", base.plusSeconds(1));
        addRun(runs, "run_c", "sess_a", base.plusSeconds(2));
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
        runs.create(new AgentRun(
            runId, sessionId, "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", RunStatus.QUEUED, null, null, createdAt, null));
    }
}
