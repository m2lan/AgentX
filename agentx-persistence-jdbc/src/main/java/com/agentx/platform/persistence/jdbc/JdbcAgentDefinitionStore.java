package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.agent.AgentDefinitionStore;
import com.agentx.platform.core.agent.AgentDraft;
import com.agentx.platform.core.agent.AgentDraftInput;
import com.agentx.platform.core.agent.AgentRecord;
import com.agentx.platform.core.agent.AgentStatus;
import com.agentx.platform.core.agent.AgentVersion;
import com.agentx.platform.core.error.PlatformException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * JDBC adapter for managed agent drafts and immutable published versions.
 * Draft updates and publishes use conditional SQL so concurrent writers see a
 * conflict instead of overwriting a newer revision; version numbers are
 * assigned inside the publish transaction.
 */
public final class JdbcAgentDefinitionStore implements AgentDefinitionStore {

    private static final TypeReference<List<String>> TOOLS_TYPE = new TypeReference<>() {
    };
    private static final String DEFINITION_COLUMNS = """
        tenant_id, workspace_id, agent_id, name, description, system_prompt,
        model_ref, tools_json, revision, latest_version, published_version,
        published_revision, created_at, created_by, updated_at, updated_by, status,
        knowledge_config_json
        """;
    private static final String VERSION_COLUMNS = """
        tenant_id, workspace_id, agent_id, version, source_revision, name,
        description, system_prompt, model_ref, tools_json, published_at, published_by,
        knowledge_config_json
        """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final RowMapper<AgentRecord> definitionMapper = this::mapDefinition;
    private final RowMapper<AgentVersion> versionMapper = this::mapVersion;

    public JdbcAgentDefinitionStore(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json
    ) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
    }

    @Override
    public AgentRecord create(AgentRecord initial) {
        AgentDraft draft = initial.draft();
        try {
            jdbc.update(
                """
                    INSERT INTO agentx_agent_definition
                        (tenant_id, workspace_id, agent_id, name, description, system_prompt,
                         model_ref, tools_json, revision, latest_version, published_version,
                         published_revision, created_at, created_by, updated_at, updated_by,
                         status, knowledge_config_json)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                initial.tenantId(),
                initial.workspaceId(),
                initial.agentId(),
                draft.name(),
                draft.description(),
                draft.systemPrompt(),
                draft.modelRef(),
                writeTools(draft.tools()),
                draft.revision(),
                initial.latestVersion(),
                initial.publishedVersion(),
                initial.publishedRevision(),
                JdbcValues.timestamp(initial.createdAt()),
                initial.createdBy(),
                JdbcValues.timestamp(draft.updatedAt()),
                draft.updatedBy(),
                initial.status().name(),
                writeKnowledgeConfig(
                    draft.knowledgeBaseIds(), draft.knowledgeTopK(),
                    draft.knowledgeMinScore(), draft.knowledgeMaxContextChars())
            );
        } catch (DataIntegrityViolationException duplicate) {
            throw conflict("Agent already exists");
        }
        return initial;
    }

    @Override
    public Optional<AgentRecord> find(String tenantId, String workspaceId, String agentId) {
        return jdbc.query(
            "SELECT " + DEFINITION_COLUMNS + " FROM agentx_agent_definition "
                + "WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?",
            definitionMapper,
            tenantId, workspaceId, agentId
        ).stream().findFirst();
    }

    @Override
    public List<AgentRecord> list(
        String tenantId,
        String workspaceId,
        Instant beforeUpdatedAt,
        String beforeAgentId,
        int limit
    ) {
        StringBuilder sql = new StringBuilder(
            "SELECT " + DEFINITION_COLUMNS + " FROM agentx_agent_definition "
                + "WHERE tenant_id = ? AND workspace_id = ?");
        List<Object> arguments = new ArrayList<>();
        arguments.add(tenantId);
        arguments.add(workspaceId);
        if (beforeUpdatedAt != null) {
            sql.append(" AND (updated_at < ? OR (updated_at = ? AND agent_id < ?))");
            long millis = beforeUpdatedAt.toEpochMilli();
            arguments.add(millis);
            arguments.add(millis);
            arguments.add(beforeAgentId);
        }
        sql.append(" ORDER BY updated_at DESC, agent_id DESC LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), definitionMapper, arguments.toArray());
    }

    @Override
    public Optional<AgentVersion> latestVersion(
        String tenantId,
        String workspaceId,
        String agentId
    ) {
        return jdbc.query(
            "SELECT " + VERSION_COLUMNS + " FROM agentx_agent_version "
                + "WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ? "
                + "ORDER BY version DESC LIMIT 1",
            versionMapper,
            tenantId, workspaceId, agentId
        ).stream().findFirst();
    }

    @Override
    public Optional<AgentVersion> findVersion(
        String tenantId,
        String workspaceId,
        String agentId,
        long version
    ) {
        return jdbc.query(
            "SELECT " + VERSION_COLUMNS + " FROM agentx_agent_version "
                + "WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ? AND version = ?",
            versionMapper,
            tenantId, workspaceId, agentId, version
        ).stream().findFirst();
    }

    @Override
    public List<AgentVersion> versions(String tenantId, String workspaceId, String agentId) {
        return jdbc.query(
            "SELECT " + VERSION_COLUMNS + " FROM agentx_agent_version "
                + "WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ? "
                + "ORDER BY version DESC",
            versionMapper,
            tenantId, workspaceId, agentId
        );
    }

    @Override
    public AgentRecord updateDraft(
        String tenantId,
        String workspaceId,
        String agentId,
        long expectedRevision,
        AgentDraftInput input,
        Instant now,
        String actor
    ) {
        return transactions.execute(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_agent_definition
                    SET name = ?, description = ?, system_prompt = ?, model_ref = ?,
                        tools_json = ?, knowledge_config_json = ?,
                        revision = revision + 1, updated_at = ?, updated_by = ?
                    WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ? AND revision = ?
                    """,
                input.name(),
                input.description(),
                input.systemPrompt(),
                input.modelRef(),
                writeTools(input.tools()),
                writeKnowledgeConfig(
                    input.knowledgeBaseIds(), input.knowledgeTopK(),
                    input.knowledgeMinScore(), input.knowledgeMaxContextChars()),
                JdbcValues.timestamp(now),
                actor,
                tenantId,
                workspaceId,
                agentId,
                expectedRevision
            );
            if (updated != 1) {
                AgentRecord existing = find(tenantId, workspaceId, agentId).orElse(null);
                if (existing == null) {
                    throw PlatformException.notFound("Agent not found");
                }
                throw conflict("Agent draft has been modified; reload and retry");
            }
            return find(tenantId, workspaceId, agentId)
                .orElseThrow(() -> PlatformException.notFound("Agent not found"));
        });
    }

    @Override
    public AgentVersion publish(
        String tenantId,
        String workspaceId,
        String agentId,
        long expectedRevision,
        Instant now,
        String actor
    ) {
        return transactions.execute(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_agent_definition
                    SET latest_version = latest_version + 1,
                        published_version = latest_version + 1,
                        published_revision = revision,
                        updated_at = ?,
                        updated_by = ?
                    WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                      AND revision = ? AND published_revision <> revision
                    """,
                JdbcValues.timestamp(now),
                actor,
                tenantId,
                workspaceId,
                agentId,
                expectedRevision
            );
            if (updated != 1) {
                AgentRecord existing = find(tenantId, workspaceId, agentId).orElse(null);
                if (existing == null) {
                    throw PlatformException.notFound("Agent not found");
                }
                if (existing.draft().revision() != expectedRevision) {
                    throw conflict("Agent draft has been modified; reload and retry");
                }
                if (existing.publishedRevision() == expectedRevision) {
                    throw conflict("Agent draft revision is already published");
                }
                throw conflict("Agent publish conflict");
            }
            AgentRecord record = find(tenantId, workspaceId, agentId)
                .orElseThrow(() -> PlatformException.notFound("Agent not found"));
            AgentDraft draft = record.draft();
            AgentVersion version = new AgentVersion(
                record.latestVersion(),
                draft.revision(),
                draft.name(),
                draft.description(),
                draft.systemPrompt(),
                draft.modelRef(),
                draft.tools(),
                now,
                actor,
                draft.knowledgeBaseIds(),
                draft.knowledgeTopK(),
                draft.knowledgeMinScore(),
                draft.knowledgeMaxContextChars()
            );
            jdbc.update(
                """
                    INSERT INTO agentx_agent_version
                        (tenant_id, workspace_id, agent_id, version, source_revision,
                         name, description, system_prompt, model_ref, tools_json,
                         published_at, published_by, knowledge_config_json)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                tenantId,
                workspaceId,
                agentId,
                version.version(),
                version.sourceRevision(),
                version.name(),
                version.description(),
                version.systemPrompt(),
                version.modelRef(),
                writeTools(version.tools()),
                JdbcValues.timestamp(version.publishedAt()),
                version.publishedBy(),
                writeKnowledgeConfig(
                    version.knowledgeBaseIds(), version.knowledgeTopK(),
                    version.knowledgeMinScore(), version.knowledgeMaxContextChars())
            );
            return version;
        });
    }

    @Override
    public AgentRecord updateStatus(
        String tenantId,
        String workspaceId,
        String agentId,
        AgentStatus status,
        Instant now,
        String actor
    ) {
        return transactions.execute(transaction -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_agent_definition
                    SET status = ?, updated_at = ?, updated_by = ?
                    WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ? AND status <> ?
                    """,
                status.name(), JdbcValues.timestamp(now), actor,
                tenantId, workspaceId, agentId, status.name());
            AgentRecord existing = find(tenantId, workspaceId, agentId).orElse(null);
            if (existing == null) {
                throw PlatformException.notFound("Agent not found");
            }
            if (updated == 1 || existing.status() == status) {
                return existing;
            }
            throw conflict("Agent status transition conflict");
        });
    }

    private AgentRecord mapDefinition(ResultSet resultSet, int rowNumber) throws SQLException {
        long publishedVersionValue = resultSet.getLong("published_version");
        Long publishedVersion = resultSet.wasNull() ? null : publishedVersionValue;
        Instant updatedAt = JdbcValues.instant(resultSet, "updated_at");
        KnowledgeConfig knowledge = readKnowledgeConfig(
            resultSet.getString("knowledge_config_json"));
        AgentDraft draft = new AgentDraft(
            resultSet.getString("name"),
            resultSet.getString("description"),
            resultSet.getString("system_prompt"),
            resultSet.getString("model_ref"),
            readTools(resultSet.getString("tools_json")),
            resultSet.getLong("revision"),
            updatedAt,
            resultSet.getString("updated_by"),
            knowledge.knowledgeBaseIds(),
            knowledge.knowledgeTopK(),
            knowledge.knowledgeMinScore(),
            knowledge.knowledgeMaxContextChars()
        );
        return new AgentRecord(
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("agent_id"),
            draft,
            resultSet.getLong("latest_version"),
            publishedVersion,
            resultSet.getLong("published_revision"),
            JdbcValues.instant(resultSet, "created_at"),
            resultSet.getString("created_by"),
            AgentStatus.valueOf(resultSet.getString("status"))
        );
    }

    private AgentVersion mapVersion(ResultSet resultSet, int rowNumber) throws SQLException {
        KnowledgeConfig knowledge = readKnowledgeConfig(
            resultSet.getString("knowledge_config_json"));
        return new AgentVersion(
            resultSet.getLong("version"),
            resultSet.getLong("source_revision"),
            resultSet.getString("name"),
            resultSet.getString("description"),
            resultSet.getString("system_prompt"),
            resultSet.getString("model_ref"),
            readTools(resultSet.getString("tools_json")),
            JdbcValues.instant(resultSet, "published_at"),
            resultSet.getString("published_by"),
            knowledge.knowledgeBaseIds(),
            knowledge.knowledgeTopK(),
            knowledge.knowledgeMinScore(),
            knowledge.knowledgeMaxContextChars()
        );
    }

    private String writeTools(List<String> tools) {
        try {
            return json.writeValueAsString(tools == null ? List.of() : tools);
        } catch (Exception e) {
            throw new IllegalStateException("Agent tools are not JSON-serializable", e);
        }
    }

    private List<String> readTools(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        try {
            return List.copyOf(json.readValue(value, TOOLS_TYPE));
        } catch (Exception e) {
            throw new IllegalStateException("Stored agent tools are not valid JSON", e);
        }
    }

    private String writeKnowledgeConfig(
        List<String> knowledgeBaseIds,
        int knowledgeTopK,
        double knowledgeMinScore,
        int knowledgeMaxContextChars
    ) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("knowledgeBaseIds",
            knowledgeBaseIds == null ? List.of() : knowledgeBaseIds);
        value.put("knowledgeTopK", knowledgeTopK);
        value.put("knowledgeMinScore", knowledgeMinScore);
        value.put("knowledgeMaxContextChars", knowledgeMaxContextChars);
        try {
            return json.writeValueAsString(value);
        } catch (Exception failure) {
            throw new IllegalStateException(
                "Agent knowledge configuration is not JSON-serializable", failure);
        }
    }

    private KnowledgeConfig readKnowledgeConfig(String value) {
        if (value == null || value.isBlank()) {
            return new KnowledgeConfig(List.of(), 5, 0.0, 4_000);
        }
        try {
            JsonNode node = json.readTree(value);
            List<String> ids = new ArrayList<>();
            JsonNode idsNode = node.path("knowledgeBaseIds");
            if (idsNode.isArray()) {
                for (JsonNode id : idsNode) {
                    if (id.isTextual()) {
                        ids.add(id.asText());
                    }
                }
            }
            int topK = node.path("knowledgeTopK").isNumber()
                ? node.path("knowledgeTopK").asInt() : 5;
            double minScore = node.path("knowledgeMinScore").isNumber()
                ? node.path("knowledgeMinScore").asDouble() : 0.0;
            int maxContext = node.path("knowledgeMaxContextChars").isNumber()
                ? node.path("knowledgeMaxContextChars").asInt() : 4_000;
            return new KnowledgeConfig(ids, topK, minScore, maxContext);
        } catch (Exception malformed) {
            throw new IllegalStateException(
                "Stored agent knowledge configuration is not valid JSON", malformed);
        }
    }

    private record KnowledgeConfig(
        List<String> knowledgeBaseIds,
        int knowledgeTopK,
        double knowledgeMinScore,
        int knowledgeMaxContextChars
    ) {
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
