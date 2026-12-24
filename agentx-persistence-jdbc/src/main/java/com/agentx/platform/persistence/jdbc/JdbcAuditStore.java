package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.audit.AuditStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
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
        int limit
    ) {
        return jdbc.query(
            """
                SELECT e.run_id, e.sequence, e.type, e.occurred_at, e.data_json,
                       r.external_user_id
                FROM agentx_run_event e
                JOIN agentx_run r ON r.run_id = e.run_id
                WHERE e.type IN ('tool.call.started', 'tool.call.completed', 'tool.call.failed')
                  AND r.tenant_id = ?
                  AND r.workspace_id = ?
                  AND r.agent_id = ?
                ORDER BY e.occurred_at DESC, e.sequence DESC, e.run_id DESC
                LIMIT ?
                """,
            this::map,
            tenantId, workspaceId, agentId, limit
        );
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
