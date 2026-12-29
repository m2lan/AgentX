package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.console.AdminAuditEntry;
import com.agentx.platform.core.console.AdminAuditStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Append-only JDBC admin-operation audit store.
 */
public final class JdbcAdminAuditStore implements AdminAuditStore {

    private final JdbcTemplate jdbc;
    private final RowMapper<AdminAuditEntry> mapper = this::map;

    public JdbcAdminAuditStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void append(AdminAuditEntry entry) {
        jdbc.update(
            """
                INSERT INTO agentx_console_admin_audit
                    (audit_id, username, tenant_id, workspace_id, roles, action,
                     target_type, target_id, result, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            entry.auditId(), entry.username(), entry.tenantId(), entry.workspaceId(),
            roles(entry.roles()), entry.action(), entry.targetType(), entry.targetId(),
            entry.result(), JdbcValues.timestamp(entry.occurredAt()));
    }

    @Override
    public List<AdminAuditEntry> findForScope(
        String tenantId,
        String workspaceId,
        Instant beforeOccurredAt,
        String beforeAuditId,
        int limit
    ) {
        StringBuilder sql = new StringBuilder(
            """
                SELECT * FROM agentx_console_admin_audit
                WHERE tenant_id = ? AND workspace_id = ?
                """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(tenantId);
        arguments.add(workspaceId);
        if (beforeOccurredAt != null) {
            sql.append(
                " AND (occurred_at < ? OR (occurred_at = ? AND audit_id < ?))");
            arguments.add(JdbcValues.timestamp(beforeOccurredAt));
            arguments.add(JdbcValues.timestamp(beforeOccurredAt));
            arguments.add(beforeAuditId);
        }
        sql.append(" ORDER BY occurred_at DESC, audit_id DESC LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), mapper, arguments.toArray());
    }

    private AdminAuditEntry map(ResultSet resultSet, int rowNumber) throws SQLException {
        return new AdminAuditEntry(
            resultSet.getString("audit_id"),
            resultSet.getString("username"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            parseRoles(resultSet.getString("roles")),
            resultSet.getString("action"),
            resultSet.getString("target_type"),
            resultSet.getString("target_id"),
            resultSet.getString("result"),
            JdbcValues.instant(resultSet, "occurred_at")
        );
    }

    private static String roles(Set<String> roles) {
        return roles.stream().sorted().collect(Collectors.joining(","));
    }

    private static Set<String> parseRoles(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(","))
            .map(String::trim)
            .filter(part -> !part.isEmpty())
            .collect(Collectors.toCollection(TreeSet::new));
    }
}
