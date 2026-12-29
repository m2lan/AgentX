package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ApprovalVote;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.approval.PendingApprovalCursor;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.event.RunEventNotifier;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.protocol.RunEventTypes;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC implementation of durable write-tool approvals and their public events.
 *
 * <p>Every transition locks the parent {@code agentx_run} row first (matching
 * JdbcRunStore's lock order to avoid deadlocks and to serialize event sequence
 * numbers), then conditionally updates the approval row and appends the public
 * event in the same transaction. Locking the run row on PENDING creation also
 * closes the race where a concurrent cancel committed between an INSERT SELECT
 * snapshot and its insert.</p>
 */
public final class JdbcToolApprovalStore implements ToolApprovalStore {

    private static final TypeReference<Map<String, Object>> ARGUMENTS_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final RunEventNotifier notifier;
    private final RowMapper<ToolApproval> mapper = this::map;

    public JdbcToolApprovalStore(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json
    ) {
        this(jdbc, transactions, json, RunEventNotifier.NOOP);
    }

    public JdbcToolApprovalStore(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json,
        RunEventNotifier notifier
    ) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.json = Objects.requireNonNull(json, "json");
        this.notifier = notifier == null ? RunEventNotifier.NOOP : notifier;
    }

    public JdbcToolApprovalStore(JdbcTemplate jdbc, ObjectMapper json) {
        this(jdbc, json, RunEventNotifier.NOOP);
    }

    public JdbcToolApprovalStore(
        JdbcTemplate jdbc,
        ObjectMapper json,
        RunEventNotifier notifier
    ) {
        this(jdbc, new TransactionTemplate(
            new DataSourceTransactionManager(Objects.requireNonNull(jdbc, "jdbc").getDataSource())),
            json, notifier);
    }

    @Override
    public void createPending(ToolApproval approval, Instant now) {
        if (approval.status() != ToolApprovalStatus.PENDING) {
            throw new IllegalArgumentException("A new tool approval must be PENDING");
        }
        transactions.executeWithoutResult(status -> {
            int locked = lockRunForNewApproval(approval.runId(), now);
            if (locked != 1) {
                throw conflict("Run is not running with a live lease");
            }
            jdbc.update(
                """
                    INSERT INTO agentx_tool_approval
                        (approval_id, run_id, tool_call_id, tool_name, arguments_json,
                         status, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                approval.approvalId(), approval.runId(), approval.toolCallId(),
                approval.toolName(), writeArguments(approval.arguments()), approval.status().name(),
                JdbcValues.timestamp(approval.createdAt())
            );
            JdbcRunEvents.appendApproval(
                jdbc, json, notifier, approval.runId(), RunEventTypes.APPROVAL_REQUESTED,
                approval.approvalId(), approval.toolCallId(), approval.toolName(), "pending", now);
        });
    }

    @Override
    public Optional<ToolApproval> findById(String approvalId) {
        return jdbc.query(
            "SELECT * FROM agentx_tool_approval WHERE approval_id = ?", mapper, approvalId
        ).stream().findFirst();
    }

    @Override
    public List<ToolApproval> findByRun(String runId) {
        return jdbc.query(
            """
                SELECT * FROM agentx_tool_approval
                WHERE run_id = ?
                ORDER BY created_at, approval_id
                """,
            mapper, runId
        );
    }

    @Override
    public List<ToolApproval> findPendingForApprover(
        String tenantId,
        String workspaceId,
        String agentId,
        String excludeExternalUserId,
        String toolName,
        String externalUserId,
        PendingApprovalCursor after,
        int limit
    ) {
        StringBuilder sql = new StringBuilder(
            """
                SELECT a.*
                FROM agentx_tool_approval a
                JOIN agentx_run r ON r.run_id = a.run_id
                WHERE a.status = 'PENDING'
                  AND r.status = 'RUNNING'
                  AND r.tenant_id = ?
                  AND r.workspace_id = ?
                  AND r.agent_id = ?
                  AND r.external_user_id <> ?
                """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(tenantId);
        arguments.add(workspaceId);
        arguments.add(agentId);
        arguments.add(excludeExternalUserId);
        if (toolName != null) {
            sql.append(" AND a.tool_name = ?");
            arguments.add(toolName);
        }
        if (externalUserId != null) {
            sql.append(" AND r.external_user_id = ?");
            arguments.add(externalUserId);
        }
        if (after != null) {
            sql.append(
                " AND (a.created_at > ? OR (a.created_at = ? AND a.approval_id > ?))");
            long createdAt = after.createdAt().toEpochMilli();
            arguments.add(createdAt);
            arguments.add(createdAt);
            arguments.add(after.approvalId());
        }
        sql.append(" ORDER BY a.created_at, a.approval_id LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), mapper, arguments.toArray());
    }

    @Override
    public ToolApproval decide(
        String approvalId,
        ToolApprovalStatus decision,
        String decidedBy,
        Instant decidedAt
    ) {
        return decideWithReason(approvalId, decision, decidedBy, decidedAt, null);
    }

    @Override
    public ToolApproval decideWithReason(
        String approvalId,
        ToolApprovalStatus decision,
        String decidedBy,
        Instant decidedAt,
        String reason
    ) {
        if (decision != ToolApprovalStatus.APPROVED && decision != ToolApprovalStatus.REJECTED) {
            throw new IllegalArgumentException("Approval decision must be APPROVED or REJECTED");
        }
        return transactions.execute(status -> {
            String runId = lockRunOfApproval(approvalId);
            int updated = jdbc.update(
                """
                    UPDATE agentx_tool_approval
                    SET status = ?, decided_at = ?, decided_by = ?, decision_reason = ?
                    WHERE approval_id = ? AND status = ?
                      AND EXISTS (
                          SELECT 1 FROM agentx_run r
                          WHERE r.run_id = agentx_tool_approval.run_id
                            AND r.status = ?
                            AND (r.lease_expires_at > ?
                                 OR EXISTS (
                                     SELECT 1 FROM agentx_approval_checkpoint c
                                     WHERE c.approval_id = agentx_tool_approval.approval_id
                                       AND c.run_id = r.run_id
                                       AND c.status = 'WAITING_APPROVAL'))
                      )
                    """,
                decision.name(), JdbcValues.timestamp(decidedAt), decidedBy, reason,
                approvalId, ToolApprovalStatus.PENDING.name(),
                RunStatus.RUNNING.name(), JdbcValues.timestamp(decidedAt)
            );
            if (updated == 1) {
                ToolApproval row = require(approvalId);
                JdbcRunEvents.appendApproval(
                    jdbc, json, notifier, runId, RunEventTypes.APPROVAL_DECIDED,
                    row.approvalId(), row.toolCallId(), row.toolName(),
                    decision.name().toLowerCase(Locale.ROOT), decidedAt);
            }
            return require(approvalId);
        });
    }

    @Override
    public boolean supportsApprovalQuorum() {
        return true;
    }

    @Override
    public int approvalCount(String approvalId) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_tool_approval_vote WHERE approval_id = ?",
            Integer.class, approvalId);
        return count == null ? 0 : count;
    }

    @Override
    public List<ApprovalVote> votes(String approvalId) {
        return jdbc.query(
            """
                SELECT approver_external_user_id, decided_at, reason
                FROM agentx_tool_approval_vote
                WHERE approval_id = ?
                ORDER BY decided_at, approver_external_user_id
                """,
            (resultSet, rowNumber) -> new ApprovalVote(
                resultSet.getString("approver_external_user_id"),
                JdbcValues.instant(resultSet, "decided_at"),
                resultSet.getString("reason")),
            approvalId);
    }

    @Override
    public QuorumApproval approveWithQuorum(
        String approvalId,
        String approverExternalUserId,
        int requiredApprovals,
        Instant decidedAt
    ) {
        return approveWithQuorum(
            approvalId, approverExternalUserId, requiredApprovals, decidedAt, null);
    }

    @Override
    public QuorumApproval approveWithQuorum(
        String approvalId,
        String approverExternalUserId,
        int requiredApprovals,
        Instant decidedAt,
        String reason
    ) {
        if (requiredApprovals < 1 || requiredApprovals > 10) {
            throw new IllegalArgumentException("requiredApprovals must be between 1 and 10");
        }
        if (approverExternalUserId == null || approverExternalUserId.isBlank()
            || approverExternalUserId.length() > 128) {
            throw new IllegalArgumentException("approverExternalUserId is invalid");
        }
        Objects.requireNonNull(decidedAt, "decidedAt");
        return transactions.execute(status -> {
            String runId = lockRunOfApproval(approvalId);
            ToolApproval current = require(approvalId);
            int count = approvalCount(approvalId);
            if (current.status() != ToolApprovalStatus.PENDING) {
                return new QuorumApproval(current, count, true);
            }
            Integer active = jdbc.queryForObject(
                """
                    SELECT COUNT(*) FROM agentx_run r
                    WHERE r.run_id = ? AND r.status = ?
                      AND (r.lease_expires_at > ?
                           OR EXISTS (
                               SELECT 1 FROM agentx_approval_checkpoint c
                               WHERE c.approval_id = ? AND c.run_id = r.run_id
                                 AND c.status = 'WAITING_APPROVAL'))
                    """,
                Integer.class, runId, RunStatus.RUNNING.name(),
                JdbcValues.timestamp(decidedAt), approvalId);
            if (active == null || active == 0) {
                return new QuorumApproval(current, count, false);
            }
            jdbc.update(
                """
                    INSERT INTO agentx_tool_approval_vote
                        (approval_id, approver_external_user_id, decided_at, reason)
                    SELECT ?, ?, ?, ?
                    WHERE NOT EXISTS (
                        SELECT 1 FROM agentx_tool_approval_vote
                        WHERE approval_id = ? AND approver_external_user_id = ?
                    )
                    """,
                approvalId, approverExternalUserId, JdbcValues.timestamp(decidedAt), reason,
                approvalId, approverExternalUserId);
            count = approvalCount(approvalId);
            if (count >= requiredApprovals) {
                int updated = jdbc.update(
                    """
                        UPDATE agentx_tool_approval
                        SET status = ?, decided_at = ?, decided_by = ?, decision_reason = ?
                        WHERE approval_id = ? AND status = ?
                        """,
                    ToolApprovalStatus.APPROVED.name(), JdbcValues.timestamp(decidedAt),
                    approverExternalUserId, reason, approvalId,
                    ToolApprovalStatus.PENDING.name());
                if (updated == 1) {
                    ToolApproval row = require(approvalId);
                    JdbcRunEvents.appendApproval(
                        jdbc, json, notifier, runId, RunEventTypes.APPROVAL_DECIDED,
                        row.approvalId(), row.toolCallId(), row.toolName(),
                        "approved", decidedAt);
                }
            }
            return new QuorumApproval(require(approvalId), count, true);
        });
    }

    @Override
    public ToolApproval expire(String approvalId, Instant expiredAt) {
        return transitionPending(approvalId, ToolApprovalStatus.EXPIRED, expiredAt);
    }

    @Override
    public List<ToolApproval> expirePendingBefore(
        Instant cutoff,
        Instant expiredAt,
        int limit
    ) {
        if (cutoff == null || expiredAt == null) {
            throw new IllegalArgumentException("cutoff and expiredAt are required");
        }
        if (limit < 1) {
            return List.of();
        }
        List<ToolApproval> expired = new ArrayList<>();
        for (int scanned = 0; scanned < limit; scanned++) {
            List<String> candidates = jdbc.query(
                """
                    SELECT approval_id
                    FROM agentx_tool_approval
                    WHERE status = ? AND created_at <= ?
                    ORDER BY created_at, approval_id
                    LIMIT 1
                    """,
                (resultSet, rowNumber) -> resultSet.getString(1),
                ToolApprovalStatus.PENDING.name(), JdbcValues.timestamp(cutoff)
            );
            if (candidates.isEmpty()) {
                break;
            }
            String approvalId = candidates.get(0);
            ToolApproval expiredRow = transactions.execute(status -> {
                String runId = lockRunOfApproval(approvalId);
                int updated = jdbc.update(
                    """
                        UPDATE agentx_tool_approval
                        SET status = ?, decided_at = ?
                        WHERE approval_id = ? AND status = ? AND created_at <= ?
                        """,
                    ToolApprovalStatus.EXPIRED.name(), JdbcValues.timestamp(expiredAt),
                    approvalId, ToolApprovalStatus.PENDING.name(),
                    JdbcValues.timestamp(cutoff)
                );
                if (updated != 1) {
                    return null;
                }
                ToolApproval row = require(approvalId);
                JdbcRunEvents.appendApproval(
                    jdbc, json, notifier, runId, RunEventTypes.APPROVAL_DECIDED,
                    row.approvalId(), row.toolCallId(), row.toolName(),
                    "expired", expiredAt);
                return row;
            });
            if (expiredRow != null) {
                expired.add(expiredRow);
            }
        }
        return expired;
    }

    @Override
    public ToolApproval cancel(String approvalId, Instant cancelledAt) {
        return transitionPending(approvalId, ToolApprovalStatus.CANCELLED, cancelledAt);
    }

    @Override
    public ToolApproval complete(String approvalId, boolean success, Instant completedAt) {
        jdbc.update(
            """
                UPDATE agentx_tool_approval
                SET status = ?, completed_at = ?, error = ?
                WHERE approval_id = ? AND status = ?
                """,
            success ? ToolApprovalStatus.EXECUTED.name() : ToolApprovalStatus.FAILED.name(),
            JdbcValues.timestamp(completedAt),
            success ? null : "Write tool failed",
            approvalId, ToolApprovalStatus.APPROVED.name()
        );
        return require(approvalId);
    }

    @Override
    public int redactTerminalArgumentsBefore(Instant cutoff) {
        Objects.requireNonNull(cutoff, "cutoff");
        return jdbc.update(
            """
                UPDATE agentx_tool_approval
                SET arguments_json = '{}'
                WHERE status IN (?, ?, ?, ?, ?)
                  AND COALESCE(completed_at, decided_at, created_at) < ?
                  AND arguments_json <> '{}'
                """,
            ToolApprovalStatus.REJECTED.name(),
            ToolApprovalStatus.CANCELLED.name(),
            ToolApprovalStatus.EXPIRED.name(),
            ToolApprovalStatus.EXECUTED.name(),
            ToolApprovalStatus.FAILED.name(),
            JdbcValues.timestamp(cutoff)
        );
    }

    private ToolApproval transitionPending(
        String approvalId,
        ToolApprovalStatus target,
        Instant at
    ) {
        return transactions.execute(status -> {
            String runId = lockRunOfApproval(approvalId);
            int updated = jdbc.update(
                """
                    UPDATE agentx_tool_approval
                    SET status = ?, decided_at = ?
                    WHERE approval_id = ? AND status = ?
                    """,
                target.name(), JdbcValues.timestamp(at),
                approvalId, ToolApprovalStatus.PENDING.name()
            );
            if (updated == 1) {
                ToolApproval row = require(approvalId);
                JdbcRunEvents.appendApproval(
                    jdbc, json, notifier, runId, RunEventTypes.APPROVAL_DECIDED,
                    row.approvalId(), row.toolCallId(), row.toolName(),
                    target.name().toLowerCase(Locale.ROOT), at);
            }
            return require(approvalId);
        });
    }

    private int lockRunForNewApproval(String runId, Instant now) {
        return jdbc.update(
            """
                UPDATE agentx_run
                SET version = version + 1
                WHERE run_id = ? AND status = ? AND lease_expires_at > ?
                """,
            runId, RunStatus.RUNNING.name(), JdbcValues.timestamp(now)
        );
    }

    /**
     * Locks the parent run row and returns its run_id. Approval transitions
     * never update the approval row before locking this run row first.
     */
    private String lockRunOfApproval(String approvalId) {
        String runId = jdbc.query(
            "SELECT run_id FROM agentx_tool_approval WHERE approval_id = ?",
            (resultSet, rowNumber) -> resultSet.getString(1),
            approvalId
        ).stream().findFirst()
            .orElseThrow(() -> PlatformException.notFound("Approval not found"));
        jdbc.update("UPDATE agentx_run SET version = version + 1 WHERE run_id = ?", runId);
        return runId;
    }

    private ToolApproval require(String approvalId) {
        return findById(approvalId)
            .orElseThrow(() -> PlatformException.notFound("Approval not found"));
    }

    private ToolApproval map(ResultSet resultSet, int rowNumber) throws SQLException {
        return new ToolApproval(
            resultSet.getString("approval_id"),
            resultSet.getString("run_id"),
            resultSet.getString("tool_call_id"),
            resultSet.getString("tool_name"),
            readArguments(resultSet.getString("arguments_json")),
            ToolApprovalStatus.valueOf(resultSet.getString("status")),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "decided_at"),
            resultSet.getString("decided_by"),
            JdbcValues.instant(resultSet, "completed_at"),
            resultSet.getString("error"),
            resultSet.getString("decision_reason")
        );
    }

    private String writeArguments(Map<String, Object> arguments) {
        try {
            return json.writeValueAsString(arguments);
        } catch (Exception e) {
            throw new IllegalStateException("Tool approval arguments are not JSON-serializable", e);
        }
    }

    private Map<String, Object> readArguments(String value) {
        try {
            return json.readValue(value, ARGUMENTS_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Stored tool approval arguments are not valid JSON", e);
        }
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
