package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.operations.OperationsCounts;
import com.agentx.platform.core.operations.OperationsOverviewStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Read-only scoped counters for the console operations overview. Every query
 * filters by the supplied tenant/workspace and returns only status names and
 * counts (never prompts, arguments, replies or personal data).
 */
public final class JdbcOperationsOverviewStore implements OperationsOverviewStore {

    private final JdbcTemplate jdbc;

    public JdbcOperationsOverviewStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public OperationsCounts counts(String tenantId, String workspaceId, Instant now) {
        Objects.requireNonNull(now, "now");
        Map<String, Long> runs = statusCounts(
            """
                SELECT status, COUNT(*) FROM agentx_run
                WHERE tenant_id = ? AND workspace_id = ?
                GROUP BY status
                """,
            tenantId, workspaceId);
        Map<String, Long> approvals = statusCounts(
            """
                SELECT a.status, COUNT(*)
                FROM agentx_tool_approval a
                JOIN agentx_run r ON r.run_id = a.run_id
                WHERE r.tenant_id = ? AND r.workspace_id = ?
                GROUP BY a.status
                """,
            tenantId, workspaceId);
        Map<String, Long> documents = statusCounts(
            """
                SELECT status, COUNT(*) FROM agentx_knowledge_document
                WHERE tenant_id = ? AND workspace_id = ?
                GROUP BY status
                """,
            tenantId, workspaceId);
        long nowMillis = now.toEpochMilli();
        long leased = count(
            """
                SELECT COUNT(*) FROM agentx_run
                WHERE tenant_id = ? AND workspace_id = ?
                  AND lease_owner IS NOT NULL AND lease_expires_at > ?
                """,
            tenantId, workspaceId, nowMillis);
        long expired = count(
            """
                SELECT COUNT(*) FROM agentx_run
                WHERE tenant_id = ? AND workspace_id = ?
                  AND lease_owner IS NOT NULL AND lease_expires_at <= ?
                """,
            tenantId, workspaceId, nowMillis);
        return new OperationsCounts(runs, approvals, documents, leased, expired);
    }

    private Map<String, Long> statusCounts(String sql, Object... args) {
        TreeMap<String, Long> counts = new TreeMap<>();
        jdbc.query(sql, resultSet -> {
            counts.put(resultSet.getString(1).toLowerCase(Locale.ROOT), resultSet.getLong(2));
        }, args);
        return new LinkedHashMap<>(counts);
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
