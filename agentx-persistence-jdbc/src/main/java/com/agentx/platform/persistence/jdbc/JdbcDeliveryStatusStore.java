package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.operations.DeliveryErrorCode;
import com.agentx.platform.core.operations.DeliveryOutcome;
import com.agentx.platform.core.operations.DeliveryStatus;
import com.agentx.platform.core.operations.DeliveryStatusStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC delivery health store (V22). Counters are updated with conditional
 * UPDATE + INSERT/retry UPDATE so the same code works on SQLite, H2 and
 * PostgreSQL without SELECT ... FOR UPDATE. Only fixed channel, outcome and
 * error-code enums plus timestamps and scope identifiers are persisted.
 */
public final class JdbcDeliveryStatusStore implements DeliveryStatusStore {

    private final JdbcTemplate jdbc;

    public JdbcDeliveryStatusStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void recordSuccess(String channel, String tenantId, String workspaceId, Instant at) {
        String validChannel = requireChannel(channel);
        String tenant = requireScope("tenantId", tenantId);
        String workspace = requireScope("workspaceId", workspaceId);
        long attemptAt = requireInstant(at).toEpochMilli();
        int updated = jdbc.update(
            """
                UPDATE agentx_delivery_status
                SET last_attempt_at = ?, last_success_at = ?, last_status = 'SUCCESS',
                    consecutive_failures = 0, last_error_code = NULL
                WHERE channel = ? AND tenant_id = ? AND workspace_id = ?
                """,
            attemptAt, attemptAt, validChannel, tenant, workspace);
        if (updated == 0) {
            try {
                jdbc.update(
                    """
                        INSERT INTO agentx_delivery_status
                            (channel, tenant_id, workspace_id, last_attempt_at,
                             last_success_at, last_status, consecutive_failures, last_error_code)
                        VALUES (?, ?, ?, ?, ?, 'SUCCESS', 0, NULL)
                        """,
                    validChannel, tenant, workspace, attemptAt, attemptAt);
            } catch (DataIntegrityViolationException race) {
                int retried = jdbc.update(
                    """
                        UPDATE agentx_delivery_status
                        SET last_attempt_at = ?, last_success_at = ?, last_status = 'SUCCESS',
                            consecutive_failures = 0, last_error_code = NULL
                        WHERE channel = ? AND tenant_id = ? AND workspace_id = ?
                        """,
                    attemptAt, attemptAt, validChannel, tenant, workspace);
                if (retried == 0) {
                    throw new IllegalStateException(
                        "Delivery status row disappeared during a concurrent write", race);
                }
            }
        }
    }

    @Override
    public void recordFailure(
        String channel,
        String tenantId,
        String workspaceId,
        Instant at,
        DeliveryErrorCode errorCode
    ) {
        String validChannel = requireChannel(channel);
        String tenant = requireScope("tenantId", tenantId);
        String workspace = requireScope("workspaceId", workspaceId);
        long attemptAt = requireInstant(at).toEpochMilli();
        Objects.requireNonNull(errorCode, "errorCode");
        int updated = jdbc.update(
            """
                UPDATE agentx_delivery_status
                SET last_attempt_at = ?, last_status = 'FAILURE',
                    consecutive_failures = consecutive_failures + 1, last_error_code = ?
                WHERE channel = ? AND tenant_id = ? AND workspace_id = ?
                """,
            attemptAt, errorCode.name(), validChannel, tenant, workspace);
        if (updated == 0) {
            try {
                jdbc.update(
                    """
                        INSERT INTO agentx_delivery_status
                            (channel, tenant_id, workspace_id, last_attempt_at,
                             last_success_at, last_status, consecutive_failures, last_error_code)
                        VALUES (?, ?, ?, ?, NULL, 'FAILURE', 1, ?)
                        """,
                    validChannel, tenant, workspace, attemptAt, errorCode.name());
            } catch (DataIntegrityViolationException race) {
                int retried = jdbc.update(
                    """
                        UPDATE agentx_delivery_status
                        SET last_attempt_at = ?, last_status = 'FAILURE',
                            consecutive_failures = consecutive_failures + 1, last_error_code = ?
                        WHERE channel = ? AND tenant_id = ? AND workspace_id = ?
                        """,
                    attemptAt, errorCode.name(), validChannel, tenant, workspace);
                if (retried == 0) {
                    throw new IllegalStateException(
                        "Delivery status row disappeared during a concurrent write", race);
                }
            }
        }
    }

    @Override
    public Optional<DeliveryStatus> find(String channel, String tenantId, String workspaceId) {
        return jdbc.query(
            """
                SELECT channel, tenant_id, workspace_id, last_attempt_at, last_success_at,
                       last_status, consecutive_failures, last_error_code
                FROM agentx_delivery_status
                WHERE channel = ? AND tenant_id = ? AND workspace_id = ?
                """,
            (resultSet, rowNumber) -> new DeliveryStatus(
                resultSet.getString("channel"),
                resultSet.getString("tenant_id"),
                resultSet.getString("workspace_id"),
                Instant.ofEpochMilli(resultSet.getLong("last_attempt_at")),
                resultSet.getObject("last_success_at") == null
                    ? null : Instant.ofEpochMilli(resultSet.getLong("last_success_at")),
                DeliveryOutcome.valueOf(resultSet.getString("last_status")),
                resultSet.getInt("consecutive_failures"),
                resultSet.getString("last_error_code") == null
                    ? null : DeliveryErrorCode.valueOf(resultSet.getString("last_error_code"))
            ),
            requireChannel(channel), requireScope("tenantId", tenantId),
            requireScope("workspaceId", workspaceId)
        ).stream().findFirst();
    }

    @Override
    public List<DeliveryStatus> listByScope(String tenantId, String workspaceId) {
        return jdbc.query(
            """
                SELECT channel, tenant_id, workspace_id, last_attempt_at, last_success_at,
                       last_status, consecutive_failures, last_error_code
                FROM agentx_delivery_status
                WHERE tenant_id = ? AND workspace_id = ?
                ORDER BY channel
                """,
            (resultSet, rowNumber) -> new DeliveryStatus(
                resultSet.getString("channel"),
                resultSet.getString("tenant_id"),
                resultSet.getString("workspace_id"),
                Instant.ofEpochMilli(resultSet.getLong("last_attempt_at")),
                resultSet.getObject("last_success_at") == null
                    ? null : Instant.ofEpochMilli(resultSet.getLong("last_success_at")),
                DeliveryOutcome.valueOf(resultSet.getString("last_status")),
                resultSet.getInt("consecutive_failures"),
                resultSet.getString("last_error_code") == null
                    ? null : DeliveryErrorCode.valueOf(resultSet.getString("last_error_code"))
            ),
            requireScope("tenantId", tenantId), requireScope("workspaceId", workspaceId)
        );
    }

    private static String requireChannel(String channel) {
        if (channel == null || !CHANNELS.contains(channel)) {
            throw new IllegalArgumentException(
                "channel must be one of " + CHANNELS);
        }
        return channel;
    }

    private static String requireScope(String name, String value) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException(name + " must be a non-blank value up to 128 characters");
        }
        return value;
    }

    private static Instant requireInstant(Instant at) {
        return Objects.requireNonNull(at, "at");
    }
}
