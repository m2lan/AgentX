package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.policy.ConnectorAccessPolicyDefinition;
import com.agentx.platform.core.policy.ConnectorAccessPolicyState;
import com.agentx.platform.core.policy.ConnectorAccessPolicyVersion;
import com.agentx.platform.core.policy.ConnectorAccessPolicyVersionStore;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC policy-version store. Draft updates are revision-conditional and
 * publish/rollback append immutable version rows inside a transaction.
 */
public final class JdbcConnectorAccessPolicyStore implements ConnectorAccessPolicyVersionStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final RowMapper<ConnectorAccessPolicyState> stateMapper = this::mapState;
    private final RowMapper<ConnectorAccessPolicyVersion> versionMapper = this::mapVersion;

    public JdbcConnectorAccessPolicyStore(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json
    ) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.json = Objects.requireNonNull(json, "json");
    }

    @Override
    public Optional<ConnectorAccessPolicyState> findState(String tenantId, String workspaceId) {
        return jdbc.query(
            "SELECT * FROM agentx_connector_access_policy WHERE tenant_id = ? AND workspace_id = ?",
            stateMapper, tenantId, workspaceId
        ).stream().findFirst();
    }

    @Override
    public Optional<ConnectorAccessPolicyVersion> findVersion(
        String tenantId,
        String workspaceId,
        long version
    ) {
        return jdbc.query(
            """
                SELECT * FROM agentx_connector_access_policy_version
                WHERE tenant_id = ? AND workspace_id = ? AND version = ?
                """,
            versionMapper, tenantId, workspaceId, version
        ).stream().findFirst();
    }

    @Override
    public List<ConnectorAccessPolicyVersion> versions(String tenantId, String workspaceId) {
        return jdbc.query(
            """
                SELECT * FROM agentx_connector_access_policy_version
                WHERE tenant_id = ? AND workspace_id = ?
                ORDER BY version DESC
                """,
            versionMapper, tenantId, workspaceId
        );
    }

    @Override
    public ConnectorAccessPolicyState updateDraft(
        String tenantId,
        String workspaceId,
        long expectedRevision,
        ConnectorAccessPolicyDefinition definition,
        Instant now,
        String actor
    ) {
        if (expectedRevision == 0) {
            try {
                jdbc.update(
                    """
                        INSERT INTO agentx_connector_access_policy
                            (tenant_id, workspace_id, default_effect, rules_json, revision,
                             latest_version, published_version, published_revision,
                             updated_at, updated_by)
                        VALUES (?, ?, ?, ?, 1, 0, NULL, 0, ?, ?)
                        """,
                    tenantId, workspaceId,
                    definition.defaultDecision().name(), writeDefinition(definition),
                    JdbcValues.timestamp(now), actor);
                return requireState(tenantId, workspaceId);
            } catch (DataAccessException duplicate) {
                if (findState(tenantId, workspaceId).isPresent()) {
                    throw conflict("Policy draft already exists; reload and retry");
                }
                throw duplicate;
            }
        }
        int updated = jdbc.update(
            """
                UPDATE agentx_connector_access_policy
                SET default_effect = ?, rules_json = ?, revision = revision + 1,
                    updated_at = ?, updated_by = ?
                WHERE tenant_id = ? AND workspace_id = ? AND revision = ?
                """,
            definition.defaultDecision().name(), writeDefinition(definition),
            JdbcValues.timestamp(now), actor, tenantId, workspaceId, expectedRevision);
        if (updated != 1) {
            if (findState(tenantId, workspaceId).isEmpty()) {
                throw PlatformException.notFound("Policy draft not found");
            }
            throw conflict("Policy draft has been modified; reload and retry");
        }
        return requireState(tenantId, workspaceId);
    }

    @Override
    public ConnectorAccessPolicyVersion publish(
        String tenantId,
        String workspaceId,
        long expectedRevision,
        Instant now,
        String actor
    ) {
        return transactions.execute(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_connector_access_policy
                    SET latest_version = latest_version + 1,
                        published_version = latest_version + 1,
                        published_revision = revision,
                        updated_at = ?, updated_by = ?
                    WHERE tenant_id = ? AND workspace_id = ?
                      AND revision = ? AND published_revision <> revision
                    """,
                JdbcValues.timestamp(now), actor, tenantId, workspaceId, expectedRevision);
            if (updated != 1) {
                ConnectorAccessPolicyState existing = findState(tenantId, workspaceId).orElse(null);
                if (existing == null) {
                    throw conflict("Policy draft has not been created");
                }
                if (existing.revision() != expectedRevision) {
                    throw conflict("Policy draft has been modified; reload and retry");
                }
                if (existing.publishedRevision() == expectedRevision) {
                    throw conflict("Policy draft revision is already published");
                }
                throw conflict("Policy publish conflict");
            }
            ConnectorAccessPolicyState state = requireState(tenantId, workspaceId);
            ConnectorAccessPolicyVersion version = new ConnectorAccessPolicyVersion(
                state.latestVersion(), state.revision(), state.draft(), now, actor);
            insertVersion(tenantId, workspaceId, version);
            return version;
        });
    }

    @Override
    public ConnectorAccessPolicyVersion rollback(
        String tenantId,
        String workspaceId,
        long targetVersion,
        Long expectedPublishedVersion,
        Instant now,
        String actor
    ) {
        return transactions.execute(status -> {
            ConnectorAccessPolicyVersion target = findVersion(
                tenantId, workspaceId, targetVersion)
                .orElseThrow(() -> PlatformException.notFound("Policy version not found"));
            ConnectorAccessPolicyState existing = findState(tenantId, workspaceId)
                .orElseThrow(() -> PlatformException.notFound("Policy draft not found"));
            if (expectedPublishedVersion == null
                || !Objects.equals(existing.publishedVersion(), expectedPublishedVersion)) {
                throw conflict("Policy published version has changed; reload and retry");
            }
            int updated = jdbc.update(
                """
                    UPDATE agentx_connector_access_policy
                    SET latest_version = latest_version + 1,
                        published_version = latest_version + 1,
                        published_revision = ?,
                        updated_at = ?, updated_by = ?
                    WHERE tenant_id = ? AND workspace_id = ? AND published_version = ?
                    """,
                target.sourceRevision(), JdbcValues.timestamp(now), actor,
                tenantId, workspaceId, expectedPublishedVersion);
            if (updated != 1) {
                throw conflict("Policy rollback conflict");
            }
            ConnectorAccessPolicyState state = requireState(tenantId, workspaceId);
            ConnectorAccessPolicyVersion rollback = new ConnectorAccessPolicyVersion(
                state.latestVersion(), target.sourceRevision(), target.definition(),
                now, actor);
            insertVersion(tenantId, workspaceId, rollback);
            return rollback;
        });
    }

    @Override
    public Optional<ConnectorAccessPolicyDefinition> findPublishedDefinition(
        String tenantId,
        String workspaceId
    ) {
        return jdbc.query(
            """
                SELECT v.*
                FROM agentx_connector_access_policy p
                JOIN agentx_connector_access_policy_version v
                  ON v.tenant_id = p.tenant_id
                 AND v.workspace_id = p.workspace_id
                 AND v.version = p.published_version
                WHERE p.tenant_id = ? AND p.workspace_id = ?
                """,
            (resultSet, rowNumber) -> readDefinition(resultSet),
            tenantId, workspaceId
        ).stream().findFirst();
    }

    private void insertVersion(
        String tenantId,
        String workspaceId,
        ConnectorAccessPolicyVersion version
    ) {
        jdbc.update(
            """
                INSERT INTO agentx_connector_access_policy_version
                    (tenant_id, workspace_id, version, source_revision,
                     default_effect, rules_json, published_at, published_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
            tenantId, workspaceId, version.version(), version.sourceRevision(),
            version.definition().defaultDecision().name(),
            writeDefinition(version.definition()),
            JdbcValues.timestamp(version.publishedAt()), version.publishedBy());
    }

    private ConnectorAccessPolicyState requireState(String tenantId, String workspaceId) {
        return findState(tenantId, workspaceId)
            .orElseThrow(() -> PlatformException.notFound("Policy draft not found"));
    }

    private ConnectorAccessPolicyState mapState(ResultSet resultSet, int rowNumber)
        throws SQLException {
        long published = resultSet.getLong("published_version");
        Long publishedVersion = resultSet.wasNull() ? null : published;
        return new ConnectorAccessPolicyState(
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            readDefinition(resultSet),
            resultSet.getLong("revision"),
            resultSet.getLong("latest_version"),
            publishedVersion,
            resultSet.getLong("published_revision"),
            JdbcValues.instant(resultSet, "updated_at"),
            resultSet.getString("updated_by"));
    }

    private ConnectorAccessPolicyVersion mapVersion(ResultSet resultSet, int rowNumber)
        throws SQLException {
        return new ConnectorAccessPolicyVersion(
            resultSet.getLong("version"),
            resultSet.getLong("source_revision"),
            readDefinition(resultSet),
            JdbcValues.instant(resultSet, "published_at"),
            resultSet.getString("published_by"));
    }

    private ConnectorAccessPolicyDefinition readDefinition(ResultSet resultSet)
        throws SQLException {
        try {
            return json.readValue(
                resultSet.getString("rules_json"),
                ConnectorAccessPolicyDefinition.class);
        } catch (Exception failure) {
            throw new IllegalStateException("Stored connector access policy is not valid JSON", failure);
        }
    }

    private String writeDefinition(ConnectorAccessPolicyDefinition definition) {
        try {
            return json.writeValueAsString(definition);
        } catch (Exception failure) {
            throw new IllegalStateException("Connector access policy is not JSON-serializable", failure);
        }
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
