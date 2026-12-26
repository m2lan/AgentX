package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.oauth.OAuthAuthorizationState;
import com.agentx.platform.core.oauth.OAuthProviderConnectionCount;
import com.agentx.platform.core.oauth.OAuthUserConnection;
import com.agentx.platform.core.oauth.OAuthUserConnectionStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC storage for per-principal OAuth user connections. Token columns hold
 * only authenticated ciphertext produced by the server layer; this adapter
 * never inspects, logs or decrypts them.
 */
public final class JdbcOAuthUserConnectionStore implements OAuthUserConnectionStore {

    private final JdbcTemplate jdbc;

    public JdbcOAuthUserConnectionStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void insertState(OAuthAuthorizationState state) {
        jdbc.update(
            """
                INSERT INTO agentx_oauth_authorization_state
                    (state_id, provider, tenant_id, workspace_id, agent_id,
                     external_user_id, redirect_uri, code_verifier, expires_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            state.state(),
            state.provider(),
            state.tenantId(),
            state.workspaceId(),
            state.agentId(),
            state.externalUserId(),
            state.redirectUri(),
            state.codeVerifier(),
            JdbcValues.timestamp(state.expiresAt()),
            JdbcValues.timestamp(state.createdAt())
        );
    }

    @Override
    public Optional<OAuthAuthorizationState> findState(String state) {
        List<OAuthAuthorizationState> rows = jdbc.query(
            """
                SELECT state_id, provider, tenant_id, workspace_id, agent_id,
                       external_user_id, redirect_uri, code_verifier, expires_at, created_at
                FROM agentx_oauth_authorization_state
                WHERE state_id = ?
                """,
            (resultSet, rowNumber) -> new OAuthAuthorizationState(
                resultSet.getString("state_id"),
                resultSet.getString("provider"),
                resultSet.getString("tenant_id"),
                resultSet.getString("workspace_id"),
                resultSet.getString("agent_id"),
                resultSet.getString("external_user_id"),
                resultSet.getString("redirect_uri"),
                resultSet.getString("code_verifier"),
                JdbcValues.instant(resultSet, "expires_at"),
                JdbcValues.instant(resultSet, "created_at")
            ),
            state
        );
        return rows.stream().findFirst();
    }

    @Override
    public boolean deleteState(String state) {
        return jdbc.update(
            "DELETE FROM agentx_oauth_authorization_state WHERE state_id = ?", state) == 1;
    }

    @Override
    public int deleteExpiredStates(Instant now) {
        return jdbc.update(
            "DELETE FROM agentx_oauth_authorization_state WHERE expires_at <= ?",
            JdbcValues.timestamp(now)
        );
    }

    @Override
    public Optional<OAuthUserConnection> findConnection(
        String provider,
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId
    ) {
        List<OAuthUserConnection> rows = jdbc.query(
            """
                SELECT provider, tenant_id, workspace_id, agent_id, external_user_id,
                       access_token_ciphertext, refresh_token_ciphertext,
                       access_expires_at, scopes, connected_at, updated_at
                FROM agentx_oauth_user_connection
                WHERE provider = ? AND tenant_id = ? AND workspace_id = ?
                  AND agent_id = ? AND external_user_id = ?
                """,
            (resultSet, rowNumber) -> connection(resultSet),
            provider,
            tenantId,
            workspaceId,
            agentId,
            externalUserId
        );
        return rows.stream().findFirst();
    }

    @Override
    public void saveConnection(OAuthUserConnection connection) {
        int updated = updateConnection(connection);
        if (updated == 1) {
            return;
        }
        try {
            jdbc.update(
                """
                    INSERT INTO agentx_oauth_user_connection
                        (provider, tenant_id, workspace_id, agent_id, external_user_id,
                         access_token_ciphertext, refresh_token_ciphertext,
                         access_expires_at, scopes, connected_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                connection.provider(),
                connection.tenantId(),
                connection.workspaceId(),
                connection.agentId(),
                connection.externalUserId(),
                connection.accessTokenCiphertext(),
                connection.refreshTokenCiphertext(),
                JdbcValues.timestamp(connection.accessExpiresAt()),
                connection.scopes(),
                JdbcValues.timestamp(connection.connectedAt()),
                JdbcValues.timestamp(connection.updatedAt())
            );
        } catch (DataIntegrityViolationException concurrentInsert) {
            if (updateConnection(connection) != 1) {
                throw concurrentInsert;
            }
        }
    }

    private int updateConnection(OAuthUserConnection connection) {
        return jdbc.update(
            """
                UPDATE agentx_oauth_user_connection
                SET access_token_ciphertext = ?, refresh_token_ciphertext = ?,
                    access_expires_at = ?, scopes = ?, connected_at = ?, updated_at = ?
                WHERE provider = ? AND tenant_id = ? AND workspace_id = ?
                  AND agent_id = ? AND external_user_id = ?
                """,
            connection.accessTokenCiphertext(),
            connection.refreshTokenCiphertext(),
            JdbcValues.timestamp(connection.accessExpiresAt()),
            connection.scopes(),
            JdbcValues.timestamp(connection.connectedAt()),
            JdbcValues.timestamp(connection.updatedAt()),
            connection.provider(),
            connection.tenantId(),
            connection.workspaceId(),
            connection.agentId(),
            connection.externalUserId()
        );
    }

    @Override
    public boolean deleteConnection(
        String provider,
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId
    ) {
        return jdbc.update(
            """
                DELETE FROM agentx_oauth_user_connection
                WHERE provider = ? AND tenant_id = ? AND workspace_id = ?
                  AND agent_id = ? AND external_user_id = ?
                """,
            provider,
            tenantId,
            workspaceId,
            agentId,
            externalUserId
        ) == 1;
    }

    @Override
    public List<OAuthUserConnection> listConnections(
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId
    ) {
        return jdbc.query(
            """
                SELECT provider, tenant_id, workspace_id, agent_id, external_user_id,
                       access_token_ciphertext, refresh_token_ciphertext,
                       access_expires_at, scopes, connected_at, updated_at
                FROM agentx_oauth_user_connection
                WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                  AND external_user_id = ?
                ORDER BY provider
                """,
            (resultSet, rowNumber) -> connection(resultSet),
            tenantId,
            workspaceId,
            agentId,
            externalUserId
        );
    }

    @Override
    public List<OAuthProviderConnectionCount> countByProvider() {
        return jdbc.query(
            """
                SELECT provider, COUNT(*) AS connection_count
                FROM agentx_oauth_user_connection
                GROUP BY provider
                ORDER BY provider
                """,
            (resultSet, rowNumber) -> new OAuthProviderConnectionCount(
                resultSet.getString("provider"),
                resultSet.getLong("connection_count")
            )
        );
    }

    private static OAuthUserConnection connection(java.sql.ResultSet resultSet)
        throws java.sql.SQLException {
        return new OAuthUserConnection(
            resultSet.getString("provider"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("agent_id"),
            resultSet.getString("external_user_id"),
            resultSet.getString("access_token_ciphertext"),
            resultSet.getString("refresh_token_ciphertext"),
            JdbcValues.instant(resultSet, "access_expires_at"),
            resultSet.getString("scopes"),
            JdbcValues.instant(resultSet, "connected_at"),
            JdbcValues.instant(resultSet, "updated_at")
        );
    }
}
