package com.agentx.platform.persistence.jdbc;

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
import static org.junit.jupiter.api.Assertions.assertThrows;

class JdbcSessionRepositoryListTest {

    @Test
    void listsOnlyOwnedSessionsInStableDescendingKeysetOrder() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:session_list_"
            + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new JdbcSchemaMigrator(
            dataSource, jdbc,
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)),
            Clock.systemUTC()).migrate();
        JdbcSessionRepository repository =
            new JdbcSessionRepository(jdbc, JsonMapper.builder().build());
        Instant base = Instant.parse("2026-12-26T00:00:00Z");
        add(repository, "sess_a", "alice", "agent-1", base);
        add(repository, "sess_b", "alice", "agent-1", base.plusSeconds(1));
        add(repository, "sess_c", "alice", "agent-1", base.plusSeconds(2));
        add(repository, "sess_d", "bob", "agent-1", base.plusSeconds(3));
        add(repository, "sess_e", "alice", "agent-2", base.plusSeconds(4));

        List<AgentSession> first = repository.listOwned(
            "tenant-a", "workspace-1", "alice", "agent-1",
            null, null, 2);
        assertEquals(List.of("sess_c", "sess_b"),
            first.stream().map(AgentSession::sessionId).toList());

        List<AgentSession> second = repository.listOwned(
            "tenant-a", "workspace-1", "alice", "agent-1",
            first.get(1).updatedAt(), first.get(1).sessionId(), 2);
        assertEquals(List.of("sess_a"),
            second.stream().map(AgentSession::sessionId).toList());
        assertEquals(List.of(), repository.listOwned(
            "tenant-b", "workspace-1", "alice", "agent-1",
            null, null, 10));

        AgentSession renamed = repository.updateTitle(
            "sess_a", "Renamed", base.plusSeconds(30));
        assertEquals("Renamed", renamed.title());
        assertEquals(base.plusSeconds(30), renamed.updatedAt());
        assertEquals(List.of("Renamed"),
            repository.findById("sess_a").stream().map(AgentSession::title).toList());
        assertThrows(IllegalStateException.class,
            () -> repository.updateTitle("sess_missing", "x", base.plusSeconds(31)));
    }

    private static void add(
        JdbcSessionRepository repository,
        String id,
        String user,
        String agent,
        Instant updatedAt
    ) {
        repository.create(new AgentSession(
            id, "tenant-a", "workspace-1", user, agent,
            "title", Map.of(), updatedAt, updatedAt));
    }
}
