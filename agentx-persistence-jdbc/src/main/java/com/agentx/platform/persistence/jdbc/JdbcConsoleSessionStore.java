package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.console.ConsoleSession;
import com.agentx.platform.core.console.ConsoleSessionKind;
import com.agentx.platform.core.console.ConsoleSessionStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * JDBC console-session store. Only opaque session/CSRF values and identity /
 * scope metadata are persisted; no password is ever stored.
 */
public final class JdbcConsoleSessionStore implements ConsoleSessionStore {

    private final JdbcTemplate jdbc;
    private final RowMapper<ConsoleSession> mapper = this::map;

    public JdbcConsoleSessionStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void create(ConsoleSession session) {
        jdbc.update(
            """
                INSERT INTO agentx_console_session
                    (session_id, kind, username, tenant_id, workspace_id, agent_id,
                     external_user_id, roles, csrf_token, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            session.sessionId(), session.kind().name(), session.username(),
            session.tenantId(), session.workspaceId(),
            session.agentId().isEmpty() ? null : session.agentId(),
            session.externalUserId().isEmpty() ? null : session.externalUserId(),
            roles(session.roles()), session.csrfToken(),
            JdbcValues.timestamp(session.createdAt()),
            JdbcValues.timestamp(session.expiresAt())
        );
    }

    @Override
    public Optional<ConsoleSession> findById(String sessionId) {
        return jdbc.query(
            "SELECT * FROM agentx_console_session WHERE session_id = ?",
            mapper, sessionId
        ).stream().findFirst();
    }

    @Override
    public void delete(String sessionId) {
        jdbc.update("DELETE FROM agentx_console_session WHERE session_id = ?", sessionId);
    }

    @Override
    public int deleteExpired(Instant now) {
        return jdbc.update(
            "DELETE FROM agentx_console_session WHERE expires_at <= ?",
            JdbcValues.timestamp(now));
    }

    @Override
    public long countActive(ConsoleSessionKind kind, Instant now) {
        Long count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_console_session WHERE kind = ? AND expires_at > ?",
            Long.class, kind.name(), JdbcValues.timestamp(now));
        return count == null ? 0 : count;
    }

    private ConsoleSession map(java.sql.ResultSet resultSet, int rowNumber)
        throws java.sql.SQLException {
        return new ConsoleSession(
            resultSet.getString("session_id"),
            ConsoleSessionKind.valueOf(resultSet.getString("kind")),
            resultSet.getString("username"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("agent_id"),
            resultSet.getString("external_user_id"),
            parseRoles(resultSet.getString("roles")),
            resultSet.getString("csrf_token"),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "expires_at")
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
