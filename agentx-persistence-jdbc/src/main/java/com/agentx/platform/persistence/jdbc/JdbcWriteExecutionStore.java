package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionCursor;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.execution.WriteExecutionStore;
import com.agentx.platform.core.tool.ToolFailureKind;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC implementation of the write-execution ledger.
 *
 * <p>The unique {@code approval_id} is the execution fence. {@link #begin}
 * inserts PENDING_EXECUTION and claims EXECUTING in one transaction; a
 * concurrent loser rolls back on the unique constraint and returns false
 * without invoking the tool. Every later transition uses a conditional UPDATE
 * on the expected status, never {@code SELECT ... FOR UPDATE}.</p>
 */
public final class JdbcWriteExecutionStore implements WriteExecutionStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final RowMapper<WriteExecutionRecord> mapper = this::map;

    public JdbcWriteExecutionStore(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    public JdbcWriteExecutionStore(JdbcTemplate jdbc) {
        this(jdbc, new TransactionTemplate(
            new DataSourceTransactionManager(Objects.requireNonNull(jdbc, "jdbc").getDataSource())));
    }

    @Override
    public void createPending(WriteExecutionRecord record, Instant now) {
        if (record.status() != WriteExecutionStatus.PENDING_EXECUTION) {
            throw new IllegalArgumentException("A new write execution must be PENDING_EXECUTION");
        }
        try {
            insert(record);
        } catch (DataAccessException duplicate) {
            if (findByApprovalId(record.approvalId()).isPresent()) {
                throw conflict("Write execution already exists for this approval");
            }
            throw duplicate;
        }
    }

    @Override
    public boolean begin(WriteExecutionRecord pending, Instant startedAt) {
        if (pending.status() != WriteExecutionStatus.PENDING_EXECUTION) {
            throw new IllegalArgumentException("A new write execution must be PENDING_EXECUTION");
        }
        try {
            Boolean started = transactions.execute(status -> {
                insert(pending);
                int updated = jdbc.update(
                    """
                        UPDATE agentx_write_execution
                        SET status = ?, attempt_count = attempt_count + 1, updated_at = ?
                        WHERE execution_id = ? AND status = ?
                        """,
                    WriteExecutionStatus.EXECUTING.name(),
                    JdbcValues.timestamp(startedAt),
                    pending.executionId(),
                    WriteExecutionStatus.PENDING_EXECUTION.name()
                );
                return updated == 1;
            });
            return Boolean.TRUE.equals(started);
        } catch (DataAccessException alreadyExists) {
            // The unique approval fence rejected this caller. The winning
            // transaction owns the sole execution attempt.
            if (findByApprovalId(pending.approvalId()).isPresent()) {
                return false;
            }
            throw alreadyExists;
        }
    }

    @Override
    public boolean claimForExecution(String executionId, Instant startedAt) {
        int updated = jdbc.update(
            """
                UPDATE agentx_write_execution
                SET status = ?, attempt_count = attempt_count + 1, updated_at = ?
                WHERE execution_id = ? AND status = ?
                """,
            WriteExecutionStatus.EXECUTING.name(),
            JdbcValues.timestamp(startedAt),
            executionId,
            WriteExecutionStatus.PENDING_EXECUTION.name()
        );
        return updated == 1;
    }

    @Override
    public WriteExecutionRecord finish(
        String executionId,
        WriteExecutionStatus terminal,
        String receiptDigest,
        ToolFailureKind failureClass,
        Instant finishedAt
    ) {
        if (terminal != WriteExecutionStatus.SUCCEEDED
            && terminal != WriteExecutionStatus.FAILED
            && terminal != WriteExecutionStatus.UNKNOWN_OUTCOME) {
            throw new IllegalArgumentException("Invalid terminal execution status: " + terminal);
        }
        if (terminal == WriteExecutionStatus.SUCCEEDED && failureClass != null) {
            throw new IllegalArgumentException("A successful execution must not carry a failure class");
        }
        if (terminal != WriteExecutionStatus.SUCCEEDED && failureClass == null) {
            throw new IllegalArgumentException(terminal + " requires a failure class");
        }
        jdbc.update(
            """
                UPDATE agentx_write_execution
                SET status = ?, receipt_digest = ?, failure_class = ?,
                    finished_at = ?, updated_at = ?
                WHERE execution_id = ? AND status = ?
                """,
            terminal.name(),
            receiptDigest,
            failureClass == null ? null : failureClass.name(),
            JdbcValues.timestamp(finishedAt),
            JdbcValues.timestamp(finishedAt),
            executionId,
            WriteExecutionStatus.EXECUTING.name()
        );
        return require(executionId);
    }

    @Override
    public WriteExecutionRecord resolve(
        String executionId,
        WriteExecutionStatus resolution,
        String resolvedBy,
        String resolutionNote,
        Instant resolvedAt
    ) {
        if (resolution != WriteExecutionStatus.RESOLVED_SUCCEEDED
            && resolution != WriteExecutionStatus.RESOLVED_FAILED) {
            throw new IllegalArgumentException("Invalid resolution status: " + resolution);
        }
        jdbc.update(
            """
                UPDATE agentx_write_execution
                SET status = ?, resolved_by = ?, resolution_note = ?,
                    resolved_at = ?, updated_at = ?
                WHERE execution_id = ? AND status = ?
                """,
            resolution.name(),
            resolvedBy,
            resolutionNote,
            JdbcValues.timestamp(resolvedAt),
            JdbcValues.timestamp(resolvedAt),
            executionId,
            WriteExecutionStatus.UNKNOWN_OUTCOME.name()
        );
        return require(executionId);
    }

    @Override
    public Optional<WriteExecutionRecord> findById(String executionId) {
        return jdbc.query(
            "SELECT * FROM agentx_write_execution WHERE execution_id = ?",
            mapper, executionId
        ).stream().findFirst();
    }

    @Override
    public Optional<WriteExecutionRecord> findByApprovalId(String approvalId) {
        return jdbc.query(
            "SELECT * FROM agentx_write_execution WHERE approval_id = ?",
            mapper, approvalId
        ).stream().findFirst();
    }

    @Override
    public List<WriteExecutionRecord> findByRun(String runId) {
        return jdbc.query(
            """
                SELECT * FROM agentx_write_execution
                WHERE run_id = ?
                ORDER BY created_at, execution_id
                """,
            mapper, runId
        );
    }

    @Override
    public List<WriteExecutionRecord> findForScope(
        String tenantId,
        String workspaceId,
        String agentId,
        WriteExecutionStatus status,
        String toolName,
        String runId,
        WriteExecutionCursor before,
        int limit
    ) {
        StringBuilder sql = new StringBuilder(
            """
                SELECT * FROM agentx_write_execution
                WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(tenantId);
        arguments.add(workspaceId);
        arguments.add(agentId);
        if (status != null) {
            sql.append(" AND status = ?");
            arguments.add(status.name());
        }
        if (toolName != null) {
            sql.append(" AND tool_name = ?");
            arguments.add(toolName);
        }
        if (runId != null) {
            sql.append(" AND run_id = ?");
            arguments.add(runId);
        }
        if (before != null) {
            sql.append(
                " AND (created_at < ? OR (created_at = ? AND execution_id < ?))");
            long createdAt = before.createdAt().toEpochMilli();
            arguments.add(createdAt);
            arguments.add(createdAt);
            arguments.add(before.executionId());
        }
        sql.append(" ORDER BY created_at DESC, execution_id DESC LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), mapper, arguments.toArray());
    }

    private void insert(WriteExecutionRecord record) {
        jdbc.update(
            """
                INSERT INTO agentx_write_execution
                    (execution_id, approval_id, run_id, tool_call_id, tool_name,
                     tenant_id, workspace_id, agent_id, external_user_id,
                     status, idempotency_key, receipt_digest, failure_class,
                     attempt_count, created_at, updated_at, finished_at,
                     resolved_by, resolved_at, resolution_note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            record.executionId(), record.approvalId(), record.runId(),
            record.toolCallId(), record.toolName(), record.tenantId(),
            record.workspaceId(), record.agentId(), record.externalUserId(),
            record.status().name(), record.idempotencyKey(), record.receiptDigest(),
            record.failureClass() == null ? null : record.failureClass().name(),
            record.attemptCount(), JdbcValues.timestamp(record.createdAt()),
            JdbcValues.timestamp(record.updatedAt()),
            JdbcValues.timestamp(record.finishedAt()),
            record.resolvedBy(), JdbcValues.timestamp(record.resolvedAt()),
            record.resolutionNote()
        );
    }

    private WriteExecutionRecord require(String executionId) {
        return findById(executionId)
            .orElseThrow(() -> PlatformException.notFound("Write execution not found"));
    }

    private WriteExecutionRecord map(ResultSet resultSet, int rowNumber) throws SQLException {
        String failureClass = resultSet.getString("failure_class");
        return new WriteExecutionRecord(
            resultSet.getString("execution_id"),
            resultSet.getString("approval_id"),
            resultSet.getString("run_id"),
            resultSet.getString("tool_call_id"),
            resultSet.getString("tool_name"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("agent_id"),
            resultSet.getString("external_user_id"),
            WriteExecutionStatus.valueOf(resultSet.getString("status")),
            resultSet.getString("idempotency_key"),
            resultSet.getString("receipt_digest"),
            failureClass == null ? null : ToolFailureKind.valueOf(failureClass),
            resultSet.getInt("attempt_count"),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "updated_at"),
            JdbcValues.instant(resultSet, "finished_at"),
            resultSet.getString("resolved_by"),
            JdbcValues.instant(resultSet, "resolved_at"),
            resultSet.getString("resolution_note")
        );
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
