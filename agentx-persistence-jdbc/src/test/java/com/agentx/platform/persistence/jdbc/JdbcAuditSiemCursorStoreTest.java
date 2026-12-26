package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditCursor;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcAuditSiemCursorStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-25T08:00:00Z");

    @Test
    void forwardQueryPagesAscendingWithinScopeAndExcludesNewerOtherScope() {
        Env env = env();
        env.insertEvent("r1", 1, "tool.call.started", 100, "tenant-a", "agent-1");
        env.insertEvent("r1", 2, "tool.call.completed", 200, "tenant-a", "agent-1");
        env.insertEvent("r2", 1, "tool.call.failed", 200, "tenant-a", "agent-1");
        env.insertEvent("r2", 2, "tool.call.started", 300, "tenant-a", "agent-1");
        env.insertEvent("r3", 1, "tool.call.started", 150, "tenant-b", "agent-1");

        JdbcAuditStore store = new JdbcAuditStore(env.jdbc(), JsonMapper.builder().build());
        List<ToolCallAudit> first = store.findToolCallsAscending(
            "tenant-a", "workspace-1", "agent-1", null, 2);
        assertEquals(List.of(100L, 200L), first.stream()
            .map(audit -> audit.occurredAt().toEpochMilli()).toList());
        assertEquals(List.of(1L, 1L), first.stream().map(ToolCallAudit::sequence).toList());
        assertEquals(List.of("r1", "r2"), first.stream().map(ToolCallAudit::runId).toList());

        ToolCallAudit last = first.get(first.size() - 1);
        ToolCallAuditCursor after = new ToolCallAuditCursor(
            last.occurredAt(), last.sequence(), last.runId());
        List<ToolCallAudit> second = store.findToolCallsAscending(
            "tenant-a", "workspace-1", "agent-1", after, 10);
        assertEquals(List.of(200L, 300L), second.stream()
            .map(audit -> audit.occurredAt().toEpochMilli()).toList());
        assertEquals(List.of(2L, 2L), second.stream().map(ToolCallAudit::sequence).toList());
        assertEquals(List.of("r1", "r2"), second.stream().map(ToolCallAudit::runId).toList());
        assertTrue(store.findToolCallsAscending(
            "tenant-a", "workspace-1", "agent-1",
            new ToolCallAuditCursor(
                second.get(second.size() - 1).occurredAt(),
                second.get(second.size() - 1).sequence(),
                second.get(second.size() - 1).runId()),
            10).isEmpty());
    }

    @Test
    void cursorStoreHasSingleLeaseDurableCursorAndConditionalCommit() {
        Env env = env();
        JdbcAuditSiemCursorStore store = new JdbcAuditSiemCursorStore(env.jdbc());

        var first = store.tryClaim("owner-a", NOW, NOW.plusSeconds(60));
        assertTrue(first.isPresent());
        assertNull(first.get().cursorToken());
        assertTrue(store.tryClaim("owner-b", NOW.plusSeconds(1), NOW.plusSeconds(61)).isEmpty());
        assertTrue(store.complete("owner-a", "cursor-one", NOW.plusSeconds(1)));
        assertFalse(store.complete("owner-a", "cursor-two", NOW.plusSeconds(2)));

        var second = store.tryClaim("owner-b", NOW.plusSeconds(3), NOW.plusSeconds(63));
        assertTrue(second.isPresent());
        assertEquals("cursor-one", second.get().cursorToken());
        assertFalse(store.complete("owner-a", "wrong-owner", NOW.plusSeconds(4)));
        store.release("owner-b", NOW.plusSeconds(4));

        var third = store.tryClaim("owner-c", NOW.plusSeconds(5), NOW.plusSeconds(65));
        assertTrue(third.isPresent());
        assertEquals("cursor-one", third.get().cursorToken());

        var active = store.status().orElseThrow();
        assertEquals("cursor-one", active.cursorToken());
        assertEquals("owner-c", active.lockedBy());
        assertEquals(NOW.plusSeconds(65), active.lockedUntil());
        assertFalse(store.reset(NOW.plusSeconds(6)));
        assertTrue(store.reset(NOW.plusSeconds(66)));
        var cleared = store.status().orElseThrow();
        assertNull(cleared.cursorToken());
        assertNull(cleared.lockedBy());
        assertNull(cleared.lockedUntil());
        var fourth = store.tryClaim("owner-d", NOW.plusSeconds(67), NOW.plusSeconds(127));
        assertTrue(fourth.isPresent());
        assertNull(fourth.get().cursorToken());
    }

    private static Env env() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:siem_cursor_"
            + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new JdbcSchemaMigrator(
            dataSource,
            jdbc,
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)),
            Clock.systemUTC()
        ).migrate();
        return new Env(jdbc);
    }

    private record Env(JdbcTemplate jdbc) {

        private void insertEvent(
            String runId,
            long sequence,
            String type,
            long occurredAt,
            String tenantId,
            String agentId
        ) {
            String sessionId = "session-" + runId;
            if (jdbc.queryForObject(
                "SELECT COUNT(*) FROM agentx_session WHERE session_id = ?",
                Integer.class, sessionId) == 0) {
                jdbc.update("""
                    INSERT INTO agentx_session
                        (session_id, tenant_id, workspace_id, external_user_id, agent_id,
                         title, context_json, created_at, updated_at)
                    VALUES (?, ?, 'workspace-1', 'alice', ?, 'chat', '{}', 1, 1)
                    """, sessionId, tenantId, agentId);
                jdbc.update("""
                    INSERT INTO agentx_run
                        (run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
                         input_text, status, version, created_at)
                    VALUES (?, ?, ?, 'workspace-1', 'alice', ?, 'hello', 'SUCCEEDED', 0, 1)
                    """, runId, sessionId, tenantId, agentId);
            }
            jdbc.update("""
                INSERT INTO agentx_run_event
                    (run_id, sequence, type, occurred_at, data_json)
                VALUES (?, ?, ?, ?, '{}')
                """, runId, sequence, type, occurredAt);
        }
    }
}
