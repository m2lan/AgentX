package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class JdbcSessionRepository implements SessionRepository {

    private static final TypeReference<Map<String, Object>> CONTEXT_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RowMapper<AgentSession> rowMapper = this::map;

    public JdbcSessionRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public AgentSession create(AgentSession session) {
        jdbc.update(
            """
                INSERT INTO agentx_session
                    (session_id, tenant_id, workspace_id, external_user_id, agent_id,
                     title, context_json, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            session.sessionId(),
            session.tenantId(),
            session.workspaceId(),
            session.externalUserId(),
            session.agentId(),
            session.title(),
            writeJson(session.context()),
            JdbcValues.timestamp(session.createdAt()),
            JdbcValues.timestamp(session.updatedAt())
        );
        return session;
    }

    @Override
    public Optional<AgentSession> findById(String sessionId) {
        return jdbc.query(
            """
                SELECT session_id, tenant_id, workspace_id, external_user_id, agent_id,
                       title, context_json, created_at, updated_at
                FROM agentx_session
                WHERE session_id = ?
                """,
            rowMapper,
            sessionId
        ).stream().findFirst();
    }

    @Override
    public AgentSession updateTitle(String sessionId, String title, Instant updatedAt) {
        int updated = jdbc.update(
            """
                UPDATE agentx_session
                SET title = ?, updated_at = ?
                WHERE session_id = ?
                """,
            title,
            JdbcValues.timestamp(updatedAt),
            sessionId
        );
        if (updated != 1) {
            throw new IllegalStateException("Session not found: " + sessionId);
        }
        return findById(sessionId)
            .orElseThrow(() -> new IllegalStateException("Session not found: " + sessionId));
    }

    @Override
    public List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit
    ) {
        return listOwned(
            tenantId, workspaceId, externalUserId, agentId,
            beforeUpdatedAt, beforeSessionId, limit, null);
    }

    @Override
    public List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit,
        String titleContains
    ) {
        return listOwned(
            tenantId, workspaceId, externalUserId, agentId,
            beforeUpdatedAt, beforeSessionId, limit, titleContains, null);
    }

    @Override
    public List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit,
        String titleContains,
        Instant updatedAfter
    ) {
        return listOwned(
            tenantId, workspaceId, externalUserId, agentId,
            beforeUpdatedAt, beforeSessionId, limit, titleContains,
            updatedAfter, null);
    }

    @Override
    public List<AgentSession> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeUpdatedAt,
        String beforeSessionId,
        int limit,
        String titleContains,
        Instant updatedAfter,
        Instant updatedBefore
    ) {
        StringBuilder sql = new StringBuilder(
            """
                SELECT session_id, tenant_id, workspace_id, external_user_id, agent_id,
                       title, context_json, created_at, updated_at
                FROM agentx_session
                WHERE tenant_id = ? AND workspace_id = ?
                  AND external_user_id = ? AND agent_id = ?
                """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(tenantId);
        arguments.add(workspaceId);
        arguments.add(externalUserId);
        arguments.add(agentId);
        if (titleContains != null) {
            sql.append(" AND LOWER(title) LIKE ? ESCAPE '!'");
            String escaped = titleContains.toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
            arguments.add("%" + escaped + "%");
        }
        if (updatedAfter != null) {
            sql.append(" AND updated_at > ?");
            arguments.add(JdbcValues.timestamp(updatedAfter));
        }
        if (updatedBefore != null) {
            sql.append(" AND updated_at < ?");
            arguments.add(JdbcValues.timestamp(updatedBefore));
        }
        if (beforeUpdatedAt != null) {
            long before = JdbcValues.timestamp(beforeUpdatedAt);
            sql.append(" AND (updated_at < ? OR (updated_at = ? AND session_id < ?))");
            arguments.add(before);
            arguments.add(before);
            arguments.add(beforeSessionId);
        }
        sql.append(" ORDER BY updated_at DESC, session_id DESC LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), rowMapper, arguments.toArray());
    }

    private AgentSession map(ResultSet resultSet, int rowNumber) throws SQLException {
        return new AgentSession(
            resultSet.getString("session_id"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("external_user_id"),
            resultSet.getString("agent_id"),
            resultSet.getString("title"),
            readJson(resultSet.getString("context_json")),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "updated_at")
        );
    }

    private String writeJson(Map<String, Object> value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Session context is not JSON-serializable", e);
        }
    }

    private Map<String, Object> readJson(String value) {
        try {
            return json.readValue(value, CONTEXT_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Stored session context is not valid JSON", e);
        }
    }
}
