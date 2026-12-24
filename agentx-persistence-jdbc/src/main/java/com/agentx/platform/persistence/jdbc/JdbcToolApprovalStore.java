package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.run.RunStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * JDBC implementation of durable write-tool approvals.
 *
 * <p>Creation and approval include an atomic subquery against the owning run
 * row, so a cancelled, failed or lease-expired run cannot create or approve a
 * new write operation.</p>
 */
public final class JdbcToolApprovalStore implements ToolApprovalStore {

    private static final TypeReference<Map<String, Object>> ARGUMENTS_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RowMapper<ToolApproval> mapper = this::map;

    public JdbcToolApprovalStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void createPending(ToolApproval approval, Instant now) {
        if (approval.status() != ToolApprovalStatus.PENDING) {
            throw new IllegalArgumentException("A new tool approval must be PENDING");
        }
        int inserted = jdbc.update(
            """
                INSERT INTO agentx_tool_approval
                    (approval_id, run_id, tool_call_id, tool_name, arguments_json,
                     status, created_at)
                SELECT ?, ?, ?, ?, ?, ?, ?
                FROM agentx_run
                WHERE run_id = ? AND status = ? AND lease_expires_at > ?
                """,
            approval.approvalId(), approval.runId(), approval.toolCallId(),
            approval.toolName(), writeArguments(approval.arguments()), approval.status().name(),
            JdbcValues.timestamp(approval.createdAt()),
            approval.runId(), RunStatus.RUNNING.name(), JdbcValues.timestamp(now)
        );
        if (inserted != 1) {
            throw new PlatformException(
                PlatformException.Code.CONFLICT, "Run is not running with a live lease");
        }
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
    public ToolApproval decide(
        String approvalId,
        ToolApprovalStatus decision,
        String decidedBy,
        Instant decidedAt
    ) {
        if (decision != ToolApprovalStatus.APPROVED && decision != ToolApprovalStatus.REJECTED) {
            throw new IllegalArgumentException("Approval decision must be APPROVED or REJECTED");
        }
        jdbc.update(
            """
                UPDATE agentx_tool_approval
                SET status = ?, decided_at = ?, decided_by = ?
                WHERE approval_id = ? AND status = ?
                  AND EXISTS (
                      SELECT 1 FROM agentx_run run
                      WHERE run.run_id = agentx_tool_approval.run_id
                        AND run.status = ? AND run.lease_expires_at > ?
                  )
                """,
            decision.name(), JdbcValues.timestamp(decidedAt), decidedBy,
            approvalId, ToolApprovalStatus.PENDING.name(),
            RunStatus.RUNNING.name(), JdbcValues.timestamp(decidedAt)
        );
        return require(approvalId);
    }

    @Override
    public ToolApproval expire(String approvalId, Instant expiredAt) {
        transitionPending(approvalId, ToolApprovalStatus.EXPIRED, expiredAt);
        return require(approvalId);
    }

    @Override
    public ToolApproval cancel(String approvalId, Instant cancelledAt) {
        transitionPending(approvalId, ToolApprovalStatus.CANCELLED, cancelledAt);
        return require(approvalId);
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

    private void transitionPending(
        String approvalId,
        ToolApprovalStatus target,
        Instant at
    ) {
        jdbc.update(
            """
                UPDATE agentx_tool_approval
                SET status = ?, decided_at = ?
                WHERE approval_id = ? AND status = ?
                """,
            target.name(), JdbcValues.timestamp(at),
            approvalId, ToolApprovalStatus.PENDING.name()
        );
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
            resultSet.getString("error")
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
}
