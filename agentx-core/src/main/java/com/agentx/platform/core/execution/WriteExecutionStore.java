package com.agentx.platform.core.execution;

import com.agentx.platform.core.tool.ToolFailureKind;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Durable port for write-tool execution records.
 *
 * <p>All transitions are conditional updates. Implementations must not rely on
 * {@code SELECT ... FOR UPDATE}; the unique approval id and the expected
 * current status are the concurrency fence across SQLite, H2 and PostgreSQL.
 * A conditional no-op returns the current row so callers can distinguish an
 * idempotent race from a conflicting decision.</p>
 */
public interface WriteExecutionStore {

    /**
     * Inserts a PENDING_EXECUTION row. Throws a conflict when the approval id
     * or execution id already exists.
     */
    void createPending(WriteExecutionRecord record, Instant now);

    /**
     * Atomically inserts PENDING_EXECUTION and claims it as EXECUTING.
     *
     * @return {@code true} only for the caller that now owns the sole execution
     *         attempt for this approval; {@code false} when an execution row
     *         already exists and must not be invoked again
     */
    boolean begin(WriteExecutionRecord pending, Instant startedAt);

    /**
     * Conditionally claims an existing PENDING_EXECUTION row.
     */
    boolean claimForExecution(String executionId, Instant startedAt);

    /**
     * Conditionally moves an EXECUTING row to SUCCEEDED, FAILED or
     * UNKNOWN_OUTCOME. An existing terminal row is returned unchanged.
     */
    WriteExecutionRecord finish(
        String executionId,
        WriteExecutionStatus terminal,
        String receiptDigest,
        ToolFailureKind failureClass,
        Instant finishedAt
    );

    /**
     * Conditionally resolves UNKNOWN_OUTCOME to RESOLVED_SUCCEEDED or
     * RESOLVED_FAILED. Opposite or terminal conclusions are returned unchanged
     * for the service to report as a conflict.
     */
    WriteExecutionRecord resolve(
        String executionId,
        WriteExecutionStatus resolution,
        String resolvedBy,
        String resolutionNote,
        Instant resolvedAt
    );

    Optional<WriteExecutionRecord> findById(String executionId);

    Optional<WriteExecutionRecord> findByApprovalId(String approvalId);

    List<WriteExecutionRecord> findByRun(String runId);

    /**
     * Scoped ledger query ordered newest first by
     * {@code (created_at DESC, execution_id DESC)}. The limit is applied by the
     * store and results strictly older than {@code before} are returned when a
     * keyset position is supplied.
     */
    List<WriteExecutionRecord> findForScope(
        String tenantId,
        String workspaceId,
        String agentId,
        WriteExecutionStatus status,
        String toolName,
        String runId,
        WriteExecutionCursor before,
        int limit
    );
}
