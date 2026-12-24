package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.audit.AuditStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditCursor;
import com.agentx.platform.core.audit.ToolCallAuditFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * JDBC read adapter for connector tool-call audit metadata. It reads the
 * durable run events joined to their run owner/scope and never exposes event
 * error text, tool arguments or tool results.
 */
public final class JdbcAuditStore implements AuditStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcAuditStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<ToolCallAudit> findToolCalls(
        String tenantId,
        String workspaceId,
        String agentId,
        ToolCallAuditFilter filter,
        ToolCallAuditCursor after,
        int limit
    ) {
        StringBuilder sql = new StringBuilder(
            """
                SELECT e.run_id, e.sequence, e.type, e.occurred_at, e.data_json,
                       r.external_user_id
                FROM agentx_run_event e
                JOIN agentx_run r ON r.run_id = e.run_id
                WHERE e.type IN ('tool.call.started', 'tool.call.completed', 'tool.call.failed')
                  AND r.tenant_id = ?
                  AND r.workspace_id = ?
                  AND r.agent_id = ?
                """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(tenantId);
        arguments.add(workspaceId);
        arguments.add(agentId);
        if (filter.eventType() != null) {
            sql.append(" AND e.type = ?");
            arguments.add(filter.eventType());
        }
        if (filter.runId() != null) {
            sql.append(" AND e.run_id = ?");
            arguments.add(filter.runId());
        }
        if (filter.externalUserId() != null) {
            sql.append(" AND r.external_user_id = ?");
            arguments.add(filter.externalUserId());
        }
        if (filter.from() != null) {
            sql.append(" AND e.occurred_at >= ?");
            arguments.add(millis(filter.from()));
        }
        if (filter.to() != null) {
            sql.append(" AND e.occurred_at < ?");
            arguments.add(millis(filter.to()));
        }
        if (after != null) {
            sql.append(
                """
                     AND (e.occurred_at < ?
                          OR (e.occurred_at = ? AND e.sequence < ?)
                          OR (e.occurred_at = ? AND e.sequence = ? AND e.run_id < ?))
                """);
            long occurredAtMillis = after.occurredAt().toEpochMilli();
            arguments.add(occurredAtMillis);
            arguments.add(occurredAtMillis);
            arguments.add(after.sequence());
            arguments.add(occurredAtMillis);
            arguments.add(after.sequence());
            arguments.add(after.runId());
        }
        sql.append(" ORDER BY e.occurred_at DESC, e.sequence DESC, e.run_id DESC");
        if (filter.toolName() == null) {
            sql.append(" LIMIT ?");
            arguments.add(limit);
            return jdbc.query(sql.toString(), this::map, arguments.toArray());
        }
        // toolName lives in the structured JSON payload. Filter it while
        // scanning the already narrowed, stably ordered rows, and stop early
        // once limit matches have been collected.
        return jdbc.query(
            sql.toString(),
            resultSet -> {
                List<ToolCallAudit> matches = new ArrayList<>();
                while (matches.size() < limit && resultSet.next()) {
                    ToolCallAudit audit = map(resultSet, matches.size());
                    if (filter.toolName().equals(audit.toolName())) {
                        matches.add(audit);
                    }
                }
                return matches;
            },
            arguments.toArray()
        );
    }

    /**
     * Event times are persisted as epoch milliseconds. Bounds are compared
     * against that stored millisecond value, so {@code from} is inclusive and
     * {@code to} is exclusive at the event's persisted precision.
     */
    private static long millis(Instant instant) {
        return instant.toEpochMilli();
    }

    private ToolCallAudit map(ResultSet resultSet, int rowNumber) throws SQLException {
        Map<String, Object> data = JdbcRunEvents.readData(json, resultSet.getString("data_json"));
        String toolCallId = stringData(data, "toolCallId", "unknown-call");
        String toolName = stringData(data, "toolName", "unknown-tool");
        return new ToolCallAudit(
            resultSet.getString("run_id"),
            resultSet.getString("external_user_id"),
            toolCallId,
            toolName,
            resultSet.getString("type"),
            resultSet.getLong("sequence"),
            JdbcValues.instant(resultSet, "occurred_at")
        );
    }

    private static String stringData(Map<String, Object> data, String key, String fallback) {
        if (data == null) {
            return fallback;
        }
        Object value = data.get(key);
        return value instanceof String text && !text.isBlank() ? text : fallback;
    }
}
