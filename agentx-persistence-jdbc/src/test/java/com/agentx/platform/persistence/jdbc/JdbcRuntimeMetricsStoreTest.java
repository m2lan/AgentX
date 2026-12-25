package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JdbcRuntimeMetricsStoreTest {

    @Test
    void aggregatesOperationalCountsWithoutUserOrEventContent() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:metrics_" + UUID.randomUUID().toString().replace("-", "")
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

        jdbc.update("""
            INSERT INTO agentx_session
                (session_id, tenant_id, workspace_id, external_user_id, agent_id,
                 title, context_json, created_at, updated_at)
            VALUES ('s1', 'tenant-a', 'workspace-1', 'alice', 'agent-1', 'chat', '{}', 1, 1)
            """);
        jdbc.update("""
            INSERT INTO agentx_run
                (run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
                 input_text, status, version, created_at)
            VALUES ('r_ok', 's1', 'tenant-a', 'workspace-1', 'alice', 'agent-1',
                    'hello', 'SUCCEEDED', 0, 1),
                   ('r_queued', 's1', 'tenant-a', 'workspace-1', 'alice', 'agent-1',
                    'hello', 'QUEUED', 0, 1),
                   ('r_failed', 's1', 'tenant-a', 'workspace-1', 'alice', 'agent-1',
                    'hello', 'FAILED', 0, 1)
            """);
        jdbc.update("""
            INSERT INTO agentx_run_event (run_id, sequence, type, occurred_at)
            VALUES ('r_ok', 1, 'run.started', 1),
                   ('r_ok', 2, 'tool.call.started', 2),
                   ('r_ok', 3, 'tool.call.completed', 3),
                   ('r_queued', 1, 'tool.call.failed', 4),
                   ('r_failed', 1, 'run.failed', 5)
            """);
        jdbc.update("""
            INSERT INTO agentx_tool_approval
                (approval_id, run_id, tool_call_id, tool_name, arguments_json, status, created_at)
            VALUES ('a1', 'r_ok', 'call_1', 'lookup_customer', '{}', 'PENDING', 1),
                   ('a2', 'r_ok', 'call_2', 'create_note', '{}', 'APPROVED', 1),
                   ('a3', 'r_ok', 'call_3', 'create_note', '{}', 'EXECUTED', 1)
            """);
        jdbc.update("""
            INSERT INTO agentx_quota_window
                (tenant_id, workspace_id, agent_id, external_user_id, kind, window_start, used_count)
            VALUES ('tenant-a', 'workspace-1', 'agent-1', 'alice', 'run-start', 1000, 2),
                   ('tenant-a', 'workspace-1', 'agent-1', 'alice', 'run-start', 2000, 1),
                   ('tenant-a', 'workspace-1', 'agent-1', 'alice', 'tokens', 3000, 300)
            """);
        jdbc.update("""
            INSERT INTO agentx_cost_window
                (tenant_id, workspace_id, agent_id, external_user_id, currency, window_start, used_cost)
            VALUES ('tenant-a', 'workspace-1', 'agent-1', 'alice', 'USD', 4000, 1.25),
                   ('tenant-a', 'workspace-1', 'agent-1', 'alice', 'USD', 5000, 0.75),
                   ('tenant-a', 'workspace-1', 'agent-1', 'alice', 'CNY', 6000, 0.50)
            """);
        jdbc.update("""
            INSERT INTO agentx_oauth_user_connection
                (provider, tenant_id, workspace_id, agent_id, external_user_id,
                 access_token_ciphertext, refresh_token_ciphertext, access_expires_at,
                 scopes, connected_at, updated_at)
            VALUES ('crm', 'tenant-a', 'workspace-1', 'agent-1', 'alice',
                    'access-cipher', 'refresh-cipher', 1000, 'crm.read', 1, 1)
            """);
        jdbc.update("""
            INSERT INTO agentx_oauth_authorization_state
                (state_id, provider, tenant_id, workspace_id, agent_id, external_user_id,
                 redirect_uri, code_verifier, expires_at, created_at)
            VALUES ('state-1', 'crm', 'tenant-a', 'workspace-1', 'agent-1', 'alice',
                    'http://localhost/callback', 'verifier', 1000, 1)
            """);

        RuntimeMetricsSnapshot snapshot = new JdbcRuntimeMetricsStore(jdbc).snapshot();

        assertEquals(Map.of("succeeded", 1L, "queued", 1L, "failed", 1L), snapshot.runsByStatus());
        assertEquals(Map.of(
            "tool.call.started", 1L,
            "tool.call.completed", 1L,
            "tool.call.failed", 1L
        ), snapshot.toolEventsByType());
        assertEquals(Map.of("pending", 1L, "approved", 1L, "executed", 1L),
            snapshot.approvalsByStatus());
        assertEquals(1, snapshot.sessions());
        assertEquals(3, snapshot.runStartsUsedTotal());
        assertEquals(300, snapshot.tokensUsedTotal());
        assertEquals(Map.of("USD", 0, "CNY", 0).keySet(),
            snapshot.costUsedByCurrency().keySet());
        assertEquals(0, new BigDecimal("2.00")
            .compareTo(snapshot.costUsedByCurrency().get("USD")));
        assertEquals(0, new BigDecimal("0.50")
            .compareTo(snapshot.costUsedByCurrency().get("CNY")));
        assertEquals(3, snapshot.quotaWindowRows());
        assertEquals(1, snapshot.oauthConnections());
        assertEquals(1, snapshot.oauthStateRows());
    }
}
