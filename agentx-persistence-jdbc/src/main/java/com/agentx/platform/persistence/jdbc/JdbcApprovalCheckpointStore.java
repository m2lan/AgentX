package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ApprovalCheckpoint;
import com.agentx.platform.core.approval.ApprovalCheckpointStatus;
import com.agentx.platform.core.approval.ApprovalCheckpointStore;
import com.agentx.platform.core.error.PlatformException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC implementation of minimal approval-resume checkpoints.
 *
 * <p>The Run row's worker lease is the cross-instance fence. Claiming a
 * checkpoint and taking over the Run lease happen in one transaction using two
 * conditional UPDATEs, never {@code SELECT ... FOR UPDATE}.</p>
 */
public final class JdbcApprovalCheckpointStore implements ApprovalCheckpointStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final RowMapper<ApprovalCheckpoint> mapper = this::map;

    public JdbcApprovalCheckpointStore(
        JdbcTemplate jdbc,
        TransactionTemplate transactions
    ) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    public JdbcApprovalCheckpointStore(JdbcTemplate jdbc) {
        this(jdbc, new TransactionTemplate(
            new DataSourceTransactionManager(Objects.requireNonNull(jdbc, "jdbc").getDataSource())));
    }

    @Override
    public void createWaiting(ApprovalCheckpoint checkpoint) {
        if (checkpoint.status() != ApprovalCheckpointStatus.WAITING_APPROVAL) {
            throw new IllegalArgumentException("A new checkpoint must be WAITING_APPROVAL");
        }
        jdbc.update(
            """
                INSERT INTO agentx_approval_checkpoint
                    (checkpoint_id, approval_id, run_id, agent_version,
                     tool_call_id, tool_name, status, confirmed_result_digest,
                     attempts, claimed_by, created_at, updated_at, completed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            checkpoint.checkpointId(), checkpoint.approvalId(), checkpoint.runId(),
            checkpoint.agentVersion(), checkpoint.toolCallId(), checkpoint.toolName(),
            checkpoint.status().name(), checkpoint.confirmedResultDigest(),
            checkpoint.attempts(), checkpoint.claimedBy(),
            JdbcValues.timestamp(checkpoint.createdAt()),
            JdbcValues.timestamp(checkpoint.updatedAt()),
            JdbcValues.timestamp(checkpoint.completedAt())
        );
    }

    @Override
    public Optional<ApprovalCheckpoint> findById(String checkpointId) {
        return jdbc.query(
            "SELECT * FROM agentx_approval_checkpoint WHERE checkpoint_id = ?",
            mapper, checkpointId
        ).stream().findFirst();
    }

    @Override
    public Optional<ApprovalCheckpoint> findByApprovalId(String approvalId) {
        return jdbc.query(
            "SELECT * FROM agentx_approval_checkpoint WHERE approval_id = ?",
            mapper, approvalId
        ).stream().findFirst();
    }

    @Override
    public List<ApprovalCheckpoint> findResumable(Instant now, int limit) {
        return jdbc.query(
            """
                SELECT c.*
                FROM agentx_approval_checkpoint c
                JOIN agentx_tool_approval a ON a.approval_id = c.approval_id
                JOIN agentx_run r ON r.run_id = c.run_id
                WHERE c.status IN (?, ?)
                  AND a.status <> ?
                  AND r.status = ?
                  AND (r.lease_owner IS NULL OR r.lease_expires_at IS NULL
                       OR r.lease_expires_at <= ?)
                ORDER BY c.created_at, c.checkpoint_id
                LIMIT ?
                """,
            mapper,
            ApprovalCheckpointStatus.WAITING_APPROVAL.name(),
            ApprovalCheckpointStatus.CLAIMED.name(),
            com.agentx.platform.core.approval.ToolApprovalStatus.PENDING.name(),
            com.agentx.platform.core.run.RunStatus.RUNNING.name(),
            JdbcValues.timestamp(now),
            limit);
    }

    @Override
    public Optional<ApprovalCheckpoint> claimResumable(
        String checkpointId,
        String workerId,
        Instant now,
        Instant runLeaseExpiresAt
    ) {
        if (workerId == null || workerId.isBlank()
            || !runLeaseExpiresAt.isAfter(now)) {
            throw new IllegalArgumentException(
                "Claiming a resume checkpoint requires a worker and a future Run lease");
        }
        try {
            return transactions.execute(status -> {
                int claimed = jdbc.update(
                    """
                        UPDATE agentx_approval_checkpoint
                        SET status = ?, claimed_by = ?, attempts = attempts + 1,
                            updated_at = ?
                        WHERE checkpoint_id = ? AND status IN (?, ?)
                          AND EXISTS (
                              SELECT 1 FROM agentx_tool_approval a
                              WHERE a.approval_id = agentx_approval_checkpoint.approval_id
                                AND a.status <> ?)
                          AND EXISTS (
                              SELECT 1 FROM agentx_run r
                              WHERE r.run_id = agentx_approval_checkpoint.run_id
                                AND r.status = ?
                                AND (r.lease_owner IS NULL OR r.lease_expires_at IS NULL
                                     OR r.lease_expires_at <= ?))
                        """,
                    ApprovalCheckpointStatus.CLAIMED.name(), workerId,
                    JdbcValues.timestamp(now), checkpointId,
                    ApprovalCheckpointStatus.WAITING_APPROVAL.name(),
                    ApprovalCheckpointStatus.CLAIMED.name(),
                    com.agentx.platform.core.approval.ToolApprovalStatus.PENDING.name(),
                    com.agentx.platform.core.run.RunStatus.RUNNING.name(),
                    JdbcValues.timestamp(now)
                );
                if (claimed != 1) {
                    return Optional.<ApprovalCheckpoint>empty();
                }
                String runId = jdbc.queryForObject(
                    "SELECT run_id FROM agentx_approval_checkpoint WHERE checkpoint_id = ?",
                    String.class, checkpointId);
                int leased = jdbc.update(
                    """
                        UPDATE agentx_run
                        SET lease_owner = ?, lease_expires_at = ?, version = version + 1
                        WHERE run_id = ? AND status = ?
                          AND (lease_owner IS NULL OR lease_expires_at IS NULL
                               OR lease_expires_at <= ?)
                        """,
                    workerId, JdbcValues.timestamp(runLeaseExpiresAt), runId,
                    com.agentx.platform.core.run.RunStatus.RUNNING.name(),
                    JdbcValues.timestamp(now)
                );
                if (leased != 1) {
                    throw new ResumeLeaseLost();
                }
                return findById(checkpointId);
            });
        } catch (ResumeLeaseLost lost) {
            return Optional.empty();
        }
    }

    @Override
    public ApprovalCheckpoint complete(
        String checkpointId,
        String confirmedResultDigest,
        Instant completedAt
    ) {
        jdbc.update(
            """
                UPDATE agentx_approval_checkpoint
                SET status = ?, confirmed_result_digest = ?, completed_at = ?,
                    updated_at = ?
                WHERE checkpoint_id = ? AND status = ?
                """,
            ApprovalCheckpointStatus.COMPLETED.name(), confirmedResultDigest,
            JdbcValues.timestamp(completedAt), JdbcValues.timestamp(completedAt),
            checkpointId, ApprovalCheckpointStatus.CLAIMED.name()
        );
        return require(checkpointId);
    }

    @Override
    public ApprovalCheckpoint cancel(String checkpointId, Instant cancelledAt) {
        jdbc.update(
            """
                UPDATE agentx_approval_checkpoint
                SET status = ?, completed_at = ?, updated_at = ?
                WHERE checkpoint_id = ? AND status = ?
                """,
            ApprovalCheckpointStatus.CANCELLED.name(),
            JdbcValues.timestamp(cancelledAt), JdbcValues.timestamp(cancelledAt),
            checkpointId, ApprovalCheckpointStatus.WAITING_APPROVAL.name()
        );
        return require(checkpointId);
    }

    @Override
    public int reconcileTerminalRuns(Instant now, int limit) {
        if (now == null) {
            throw new IllegalArgumentException("now is required");
        }
        if (limit < 1) {
            return 0;
        }
        int converged = 0;
        for (int scanned = 0; scanned < limit; scanned++) {
            int updated = jdbc.update(
                """
                    UPDATE agentx_approval_checkpoint
                    SET status = CASE
                            WHEN status = 'WAITING_APPROVAL' THEN 'CANCELLED'
                            ELSE 'COMPLETED'
                        END,
                        completed_at = ?, updated_at = ?
                    WHERE checkpoint_id = (
                        SELECT c.checkpoint_id
                        FROM agentx_approval_checkpoint c
                        JOIN agentx_run r ON r.run_id = c.run_id
                        WHERE c.status IN ('WAITING_APPROVAL', 'CLAIMED')
                          AND r.status IN ('SUCCEEDED', 'FAILED', 'CANCELLED')
                        ORDER BY c.created_at, c.checkpoint_id
                        LIMIT 1
                    )
                      AND status IN ('WAITING_APPROVAL', 'CLAIMED')
                      AND EXISTS (
                          SELECT 1 FROM agentx_run r
                          WHERE r.run_id = agentx_approval_checkpoint.run_id
                            AND r.status IN ('SUCCEEDED', 'FAILED', 'CANCELLED')
                      )
                    """,
                JdbcValues.timestamp(now),
                JdbcValues.timestamp(now)
            );
            if (updated == 0) {
                break;
            }
            converged += updated;
        }
        return converged;
    }

    private ApprovalCheckpoint require(String checkpointId) {
        return findById(checkpointId)
            .orElseThrow(() -> PlatformException.notFound("Approval checkpoint not found"));
    }

    private ApprovalCheckpoint map(ResultSet resultSet, int rowNumber) throws SQLException {
        long agentVersion = resultSet.getLong("agent_version");
        Long version = resultSet.wasNull() ? null : agentVersion;
        return new ApprovalCheckpoint(
            resultSet.getString("checkpoint_id"),
            resultSet.getString("approval_id"),
            resultSet.getString("run_id"),
            version,
            resultSet.getString("tool_call_id"),
            resultSet.getString("tool_name"),
            ApprovalCheckpointStatus.valueOf(resultSet.getString("status")),
            resultSet.getString("confirmed_result_digest"),
            resultSet.getInt("attempts"),
            resultSet.getString("claimed_by"),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "updated_at"),
            JdbcValues.instant(resultSet, "completed_at")
        );
    }

    private static final class ResumeLeaseLost extends RuntimeException {
        private ResumeLeaseLost() {
            super("Run lease was taken while claiming a resume checkpoint", null, false, false);
        }
    }
}
