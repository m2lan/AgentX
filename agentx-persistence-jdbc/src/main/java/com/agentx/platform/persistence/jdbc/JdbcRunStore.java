package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.event.RunEventNotifier;
import com.agentx.platform.core.pricing.ModelCost;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunCreation;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * JDBC implementation of the run aggregate.
 *
 * <p>Every method that writes a run transition or event runs in a transaction.
 * A conditional UPDATE (including {@code version = version + 1}) both guards
 * the expected status and acquires the write lock before the corresponding
 * event is appended. This avoids database-specific SELECT ... FOR UPDATE
 * syntax and works with SQLite, H2 and PostgreSQL.</p>
 */
public final class JdbcRunStore implements RunStore {

    private static final String RUN_COLUMNS = """
        run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
        input_text, status, reply, error, created_at, completed_at, roles_json,
        agent_version
        """;
    private static final TypeReference<Set<String>> ROLES_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final RunEventNotifier notifier;
    private final RowMapper<AgentRun> runMapper = this::mapRun;
    private final RowMapper<RunEvent> eventMapper = this::mapEvent;

    public JdbcRunStore(JdbcTemplate jdbc, TransactionTemplate transactions, ObjectMapper json) {
        this(jdbc, transactions, json, RunEventNotifier.NOOP);
    }

    public JdbcRunStore(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json,
        RunEventNotifier notifier
    ) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
        this.notifier = notifier == null ? RunEventNotifier.NOOP : notifier;
    }

    @Override
    public RunCreation create(AgentRun queuedRun, String idempotencyKey) {
        if (queuedRun.status() != RunStatus.QUEUED) {
            throw PlatformException.invalid("A new run must be queued");
        }
        try {
            return transactions.execute(status -> {
                if (idempotencyKey != null) {
                    Optional<AgentRun> existing = findIdempotent(queuedRun.sessionId(), idempotencyKey);
                    if (existing.isPresent()) {
                        return new RunCreation(existing.get(), false);
                    }
                }
                jdbc.update(
                    """
                        INSERT INTO agentx_run
                            (run_id, session_id, tenant_id, workspace_id, external_user_id,
                             agent_id, input_text, status, reply, error, created_at, completed_at,
                             roles_json, agent_version)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                    queuedRun.runId(),
                    queuedRun.sessionId(),
                    queuedRun.tenantId(),
                    queuedRun.workspaceId(),
                    queuedRun.externalUserId(),
                    queuedRun.agentId(),
                    queuedRun.input(),
                    queuedRun.status().name(),
                    queuedRun.reply(),
                    queuedRun.error(),
                    JdbcValues.timestamp(queuedRun.createdAt()),
                    JdbcValues.timestamp(queuedRun.completedAt()),
                    writeRoles(queuedRun.roles()),
                    queuedRun.agentVersion()
                );
                appendEvent(queuedRun.runId(), RunEventTypes.RUN_QUEUED,
                    queuedRun.createdAt(), null, null);
                if (idempotencyKey != null) {
                    jdbc.update(
                        """
                            INSERT INTO agentx_run_idempotency
                                (session_id, idempotency_key, run_id, created_at)
                            VALUES (?, ?, ?, ?)
                            """,
                        queuedRun.sessionId(), idempotencyKey, queuedRun.runId(),
                        JdbcValues.timestamp(queuedRun.createdAt())
                    );
                }
                return new RunCreation(queuedRun, true);
            });
        } catch (DataIntegrityViolationException duplicate) {
            if (idempotencyKey == null) {
                throw duplicate;
            }
            Optional<AgentRun> existing = findIdempotent(queuedRun.sessionId(), idempotencyKey);
            if (existing.isPresent()) {
                return new RunCreation(existing.get(), false);
            }
            throw duplicate;
        }
    }

    @Override
    public Optional<AgentRun> findByIdempotencyKey(String sessionId, String idempotencyKey) {
        if (sessionId == null || idempotencyKey == null) {
            return Optional.empty();
        }
        return findIdempotent(sessionId, idempotencyKey);
    }

    @Override
    public AgentRun markRunning(
        String runId,
        String workerId,
        Instant startedAt,
        Instant leaseExpiresAt
    ) {
        if (workerId == null || workerId.isBlank() || !leaseExpiresAt.isAfter(startedAt)) {
            throw PlatformException.invalid("A running run requires an owner and a future lease");
        }
        return transactions.execute(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run
                    SET status = ?, lease_owner = ?, lease_expires_at = ?,
                        attempts = attempts + 1, version = version + 1
                    WHERE run_id = ? AND status = ?
                    """,
                RunStatus.RUNNING.name(), workerId, JdbcValues.timestamp(leaseExpiresAt),
                runId, RunStatus.QUEUED.name()
            );
            if (updated != 1) {
                throw transitionLost(runId, "Run can only start from queued");
            }
            AgentRun run = findById(runId)
                .orElseThrow(() -> PlatformException.notFound("Run not found"));
            appendEvent(runId, RunEventTypes.RUN_STARTED, startedAt, null, null);
            return run;
        });
    }

    @Override
    public boolean renewLease(
        String runId,
        String workerId,
        Instant now,
        Instant newLeaseExpiresAt
    ) {
        int updated = jdbc.update(
            """
                UPDATE agentx_run
                SET lease_expires_at = ?, version = version + 1
                WHERE run_id = ? AND status = ? AND lease_owner = ? AND lease_expires_at > ?
                """,
            JdbcValues.timestamp(newLeaseExpiresAt), runId, RunStatus.RUNNING.name(),
            workerId, JdbcValues.timestamp(now)
        );
        return updated == 1;
    }

    @Override
    public boolean releaseLeaseForSuspension(
        String runId,
        String workerId,
        Instant now
    ) {
        if (workerId == null || workerId.isBlank()) {
            throw PlatformException.invalid("A suspended run requires its worker id");
        }
        int updated = jdbc.update(
            """
                UPDATE agentx_run
                SET lease_owner = NULL, lease_expires_at = NULL, version = version + 1
                WHERE run_id = ? AND status = ? AND lease_owner = ?
                """,
            runId, RunStatus.RUNNING.name(), workerId
        );
        return updated == 1;
    }

    @Override
    public void appendMessageDelta(
        String runId,
        String workerId,
        String text,
        Instant occurredAt
    ) {
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run SET version = version + 1
                    WHERE run_id = ? AND status = ? AND lease_owner = ? AND lease_expires_at > ?
                    """,
                runId, RunStatus.RUNNING.name(), workerId, JdbcValues.timestamp(occurredAt)
            );
            if (updated != 1) {
                throw transitionLost(runId, "Message deltas require the live lease of the running worker");
            }
            appendEvent(runId, RunEventTypes.MESSAGE_DELTA, occurredAt, text, null);
        });
    }

    @Override
    public void appendToolEvent(
        String runId,
        String workerId,
        String eventType,
        String toolCallId,
        String toolName,
        String error,
        Instant occurredAt
    ) {
        if (!RunEventTypes.TOOL_CALL_STARTED.equals(eventType)
            && !RunEventTypes.TOOL_CALL_COMPLETED.equals(eventType)
            && !RunEventTypes.TOOL_CALL_FAILED.equals(eventType)) {
            throw PlatformException.invalid("Unsupported tool event type");
        }
        if (toolCallId == null || toolCallId.isBlank()
            || toolName == null || toolName.isBlank()) {
            throw PlatformException.invalid("Tool event requires a call id and tool name");
        }
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run SET version = version + 1
                    WHERE run_id = ? AND status = ? AND lease_owner = ? AND lease_expires_at > ?
                    """,
                runId, RunStatus.RUNNING.name(), workerId, JdbcValues.timestamp(occurredAt)
            );
            if (updated != 1) {
                throw transitionLost(runId, "Tool events require the live lease of the running worker");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("toolCallId", toolCallId);
            data.put("toolName", toolName);
            appendEvent(runId, eventType, occurredAt, null, error, data);
        });
    }

    @Override
    public void appendModelUsage(
        String runId,
        String workerId,
        ModelUsage usage,
        Instant occurredAt
    ) {
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run SET version = version + 1
                    WHERE run_id = ? AND status = ? AND lease_owner = ? AND lease_expires_at > ?
                    """,
                runId, RunStatus.RUNNING.name(), workerId, JdbcValues.timestamp(occurredAt)
            );
            if (updated != 1) {
                throw transitionLost(runId, "Model usage requires the live lease of the running worker");
            }
            appendEvent(runId, RunEventTypes.MODEL_USAGE, occurredAt, null, null, usage.toEventData());
        });
    }

    @Override
    public void appendModelCost(
        String runId,
        String workerId,
        ModelCost cost,
        Instant occurredAt
    ) {
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run SET version = version + 1
                    WHERE run_id = ? AND status = ? AND lease_owner = ? AND lease_expires_at > ?
                    """,
                runId, RunStatus.RUNNING.name(), workerId, JdbcValues.timestamp(occurredAt)
            );
            if (updated != 1) {
                throw transitionLost(runId, "Model cost requires the live lease of the running worker");
            }
            appendEvent(runId, RunEventTypes.MODEL_COST, occurredAt, null, null,
                cost.toEventData());
        });
    }

    @Override
    public void appendRetrievalCompleted(
        String runId,
        String workerId,
        String toolCallId,
        java.util.List<RetrievalCitation> citations,
        Instant occurredAt
    ) {
        if (toolCallId == null || toolCallId.isBlank()) {
            throw PlatformException.invalid("Retrieval event requires a tool call id");
        }
        if (citations == null || citations.size() > 20) {
            throw PlatformException.invalid(
                "Retrieval event must contain at most 20 citations");
        }
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run SET version = version + 1
                    WHERE run_id = ? AND status = ? AND lease_owner = ? AND lease_expires_at > ?
                    """,
                runId, RunStatus.RUNNING.name(), workerId,
                JdbcValues.timestamp(occurredAt)
            );
            if (updated != 1) {
                throw transitionLost(
                    runId, "Retrieval events require the live lease of the running worker");
            }
            java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
            data.put("toolCallId", toolCallId);
            data.put("citations", citations.stream()
                .map(RetrievalCitation::toEventData).toList());
            appendEvent(runId, RunEventTypes.RETRIEVAL_COMPLETED,
                occurredAt, null, null, data);
        });
    }

    @Override
    public AgentRun succeed(String runId, String workerId, String reply, Instant completedAt) {
        return terminalTransition(runId, workerId, RunStatus.SUCCEEDED, reply, null, completedAt);
    }

    @Override
    public AgentRun fail(
        String runId,
        String workerId,
        String reply,
        String error,
        Instant completedAt
    ) {
        return terminalTransition(runId, workerId, RunStatus.FAILED, reply, error, completedAt);
    }

    @Override
    public AgentRun cancel(String runId, Instant cancelledAt) {
        return transactions.execute(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run
                    SET status = ?, completed_at = ?,
                        lease_owner = NULL, lease_expires_at = NULL, version = version + 1
                    WHERE run_id = ? AND status IN (?, ?)
                    """,
                RunStatus.CANCELLED.name(), JdbcValues.timestamp(cancelledAt), runId,
                RunStatus.QUEUED.name(), RunStatus.RUNNING.name()
            );
            if (updated != 1) {
                AgentRun existing = findById(runId)
                    .orElseThrow(() -> PlatformException.notFound("Run not found"));
                if (existing.status() == RunStatus.CANCELLED) {
                    return existing;
                }
                throw conflict("Run is already terminal");
            }
            AgentRun run = findById(runId)
                .orElseThrow(() -> PlatformException.notFound("Run not found"));
            cancelPendingApprovals(runId, cancelledAt);
            cancelWaitingCheckpoints(runId, cancelledAt);
            appendEvent(runId, RunEventTypes.RUN_CANCELLED, cancelledAt, null, null);
            return run;
        });
    }

    @Override
    public int failExpiredRuns(Instant now, int limit) {
        if (limit < 1) {
            return 0;
        }
        int boundedLimit = Math.min(limit, 100);
        List<String> expiredRunIds = jdbc.query(
            """
                SELECT run_id
                FROM agentx_run
                WHERE status = ? AND (lease_expires_at IS NULL OR lease_expires_at <= ?)
                  AND NOT EXISTS (
                      SELECT 1 FROM agentx_approval_checkpoint c
                      WHERE c.run_id = agentx_run.run_id
                        AND c.status IN ('WAITING_APPROVAL', 'CLAIMED'))
                ORDER BY lease_expires_at, run_id
                LIMIT %d
                """.formatted(boundedLimit),
            (resultSet, rowNumber) -> resultSet.getString(1),
            RunStatus.RUNNING.name(),
            JdbcValues.timestamp(now)
        );
        int failedCount = 0;
        for (String runId : expiredRunIds) {
            Boolean changed = transactions.execute(status -> {
                int updated = jdbc.update(
                    """
                        UPDATE agentx_run
                        SET status = ?, error = ?, completed_at = ?,
                            lease_owner = NULL, lease_expires_at = NULL, version = version + 1
                        WHERE run_id = ? AND status = ?
                          AND (lease_expires_at IS NULL OR lease_expires_at <= ?)
                        """,
                    RunStatus.FAILED.name(), RunStore.LEASE_EXPIRED_ERROR,
                    JdbcValues.timestamp(now), runId, RunStatus.RUNNING.name(),
                    JdbcValues.timestamp(now)
                );
                if (updated != 1) {
                    return false;
                }
                cancelPendingApprovals(runId, now);
                appendEvent(runId, RunEventTypes.RUN_FAILED, now, null, RunStore.LEASE_EXPIRED_ERROR);
                return true;
            });
            if (Boolean.TRUE.equals(changed)) {
                failedCount++;
            }
        }
        return failedCount;
    }

    @Override
    public Optional<AgentRun> findById(String runId) {
        return jdbc.query(
            "SELECT " + RUN_COLUMNS + " FROM agentx_run WHERE run_id = ?",
            runMapper,
            runId
        ).stream().findFirst();
    }

    @Override
    public List<RunEvent> events(String runId) {
        return jdbc.query(
            """
                SELECT run_id, sequence, type, occurred_at, text, error, data_json
                FROM agentx_run_event
                WHERE run_id = ?
                ORDER BY sequence
                """,
            eventMapper,
            runId
        );
    }

    @Override
    public List<RunEvent> eventsAfter(String runId, long afterSequence) {
        if (afterSequence < 0) {
            throw PlatformException.invalid("afterSequence must not be negative");
        }
        return jdbc.query(
            """
                SELECT run_id, sequence, type, occurred_at, text, error, data_json
                FROM agentx_run_event
                WHERE run_id = ? AND sequence > ?
                ORDER BY sequence
                """,
            eventMapper,
            runId,
            afterSequence
        );
    }

    @Override
    public List<String> findQueuedRunIds(int limit) {
        if (limit < 1) {
            return List.of();
        }
        int boundedLimit = Math.min(limit, 100);
        return jdbc.query(
            "SELECT run_id FROM agentx_run WHERE status = ? ORDER BY created_at, run_id LIMIT "
                + boundedLimit,
            (resultSet, rowNumber) -> resultSet.getString(1),
            RunStatus.QUEUED.name()
        );
    }

    @Override
    public List<AgentRun> recentSucceededRuns(
        String sessionId,
        String excludeRunId,
        Instant completedBefore,
        int limit
    ) {
        if (limit < 1) {
            return List.of();
        }
        return jdbc.query(
            "SELECT " + RUN_COLUMNS + """
                FROM agentx_run
                WHERE session_id = ? AND run_id <> ? AND status = ? AND reply IS NOT NULL
                  AND completed_at < ?
                ORDER BY created_at DESC, completed_at DESC, run_id DESC
                LIMIT ?
                """,
            runMapper,
            sessionId,
            excludeRunId,
            RunStatus.SUCCEEDED.name(),
            JdbcValues.timestamp(completedBefore),
            Math.min(limit, 1_000)
        );
    }

    @Override
    public List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit
    ) {
        return listBySession(sessionId, beforeCreatedAt, beforeRunId, limit, null);
    }

    @Override
    public List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status
    ) {
        return listBySession(
            sessionId, beforeCreatedAt, beforeRunId, limit, status, null);
    }

    @Override
    public List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status,
        Instant createdAfter
    ) {
        return listBySession(
            sessionId, beforeCreatedAt, beforeRunId, limit, status,
            createdAfter, null);
    }

    @Override
    public List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status,
        Instant createdAfter,
        Instant createdBefore
    ) {
        if (limit < 1) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(
            "SELECT " + RUN_COLUMNS + " FROM agentx_run WHERE session_id = ?");
        List<Object> arguments = new ArrayList<>();
        arguments.add(sessionId);
        if (status != null) {
            sql.append(" AND status = ?");
            arguments.add(status.name());
        }
        if (createdAfter != null) {
            sql.append(" AND created_at > ?");
            arguments.add(JdbcValues.timestamp(createdAfter));
        }
        if (createdBefore != null) {
            sql.append(" AND created_at < ?");
            arguments.add(JdbcValues.timestamp(createdBefore));
        }
        if (beforeCreatedAt != null) {
            long before = JdbcValues.timestamp(beforeCreatedAt);
            sql.append(" AND (created_at < ? OR (created_at = ? AND run_id < ?))");
            arguments.add(before);
            arguments.add(before);
            arguments.add(beforeRunId);
        }
        sql.append(" ORDER BY created_at DESC, run_id DESC LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), runMapper, arguments.toArray());
    }

    @Override
    public List<AgentRun> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status,
        Instant createdAfter,
        Instant createdBefore
    ) {
        if (limit < 1) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(
            "SELECT " + RUN_COLUMNS + " FROM agentx_run"
                + " WHERE tenant_id = ? AND workspace_id = ?"
                + " AND external_user_id = ? AND agent_id = ?");
        List<Object> arguments = new ArrayList<>();
        arguments.add(tenantId);
        arguments.add(workspaceId);
        arguments.add(externalUserId);
        arguments.add(agentId);
        if (status != null) {
            sql.append(" AND status = ?");
            arguments.add(status.name());
        }
        if (createdAfter != null) {
            sql.append(" AND created_at > ?");
            arguments.add(JdbcValues.timestamp(createdAfter));
        }
        if (createdBefore != null) {
            sql.append(" AND created_at < ?");
            arguments.add(JdbcValues.timestamp(createdBefore));
        }
        if (beforeCreatedAt != null) {
            long before = JdbcValues.timestamp(beforeCreatedAt);
            sql.append(" AND (created_at < ? OR (created_at = ? AND run_id < ?))");
            arguments.add(before);
            arguments.add(before);
            arguments.add(beforeRunId);
        }
        sql.append(" ORDER BY created_at DESC, run_id DESC LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), runMapper, arguments.toArray());
    }

    private AgentRun terminalTransition(
        String runId,
        String workerId,
        RunStatus target,
        String reply,
        String error,
        Instant completedAt
    ) {
        return transactions.execute(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_run
                    SET status = ?, reply = ?, error = ?, completed_at = ?,
                        lease_owner = NULL, lease_expires_at = NULL, version = version + 1
                    WHERE run_id = ? AND status = ? AND lease_owner = ? AND lease_expires_at > ?
                    """,
                target.name(), reply, error, JdbcValues.timestamp(completedAt),
                runId, RunStatus.RUNNING.name(), workerId, JdbcValues.timestamp(completedAt)
            );
            if (updated != 1) {
                throw transitionLost(runId, "Run can only finish from a live, owned lease");
            }
            AgentRun run = findById(runId)
                .orElseThrow(() -> PlatformException.notFound("Run not found"));
            cancelPendingApprovals(runId, completedAt);
            cancelWaitingCheckpoints(runId, completedAt);
            String eventType = target == RunStatus.SUCCEEDED
                ? RunEventTypes.RUN_COMPLETED
                : RunEventTypes.RUN_FAILED;
            appendEvent(runId, eventType, completedAt,
                target == RunStatus.SUCCEEDED ? reply : null, error);
            return run;
        });
    }

    /**
     * Called only after this transaction has locked the run row with an UPDATE.
     * Reads the PENDING rows first so exactly the transitioned rows receive a
     * matching public approval.decided event in the same commit.
     */
    private void cancelPendingApprovals(String runId, Instant at) {
        List<PendingApprovalRow> pending = jdbc.query(
            """
                SELECT approval_id, tool_call_id, tool_name
                FROM agentx_tool_approval
                WHERE run_id = ? AND status = ?
                ORDER BY created_at, approval_id
                """,
            (resultSet, rowNumber) -> new PendingApprovalRow(
                resultSet.getString(1), resultSet.getString(2), resultSet.getString(3)),
            runId,
            ToolApprovalStatus.PENDING.name()
        );
        if (pending.isEmpty()) {
            return;
        }
        jdbc.update(
            """
                UPDATE agentx_tool_approval
                SET status = ?, decided_at = ?
                WHERE run_id = ? AND status = ?
                """,
            ToolApprovalStatus.CANCELLED.name(), JdbcValues.timestamp(at), runId,
            ToolApprovalStatus.PENDING.name()
        );
        for (PendingApprovalRow row : pending) {
            JdbcRunEvents.appendApproval(
                jdbc, json, notifier, runId, RunEventTypes.APPROVAL_DECIDED,
                row.approvalId(), row.toolCallId(), row.toolName(), "cancelled", at);
        }
    }

    private void cancelWaitingCheckpoints(String runId, Instant at) {
        jdbc.update(
            """
                UPDATE agentx_approval_checkpoint
                SET status = 'CANCELLED', completed_at = ?, updated_at = ?
                WHERE run_id = ? AND status = 'WAITING_APPROVAL'
                """,
            JdbcValues.timestamp(at), JdbcValues.timestamp(at), runId
        );
    }

    private record PendingApprovalRow(String approvalId, String toolCallId, String toolName) {
    }

    private PlatformException transitionLost(String runId, String message) {
        if (findById(runId).isEmpty()) {
            return PlatformException.notFound("Run not found");
        }
        return conflict(message);
    }

    private Optional<AgentRun> findIdempotent(String sessionId, String idempotencyKey) {
        return jdbc.query(
            """
                SELECT run_id
                FROM agentx_run_idempotency
                WHERE session_id = ? AND idempotency_key = ?
                """,
            (resultSet, rowNumber) -> resultSet.getString(1),
            sessionId,
            idempotencyKey
        ).stream().findFirst().flatMap(this::findById);
    }

    private void appendEvent(
        String runId,
        String type,
        Instant occurredAt,
        String text,
        String error
    ) {
        appendEvent(runId, type, occurredAt, text, error, null);
    }

    private void appendEvent(
        String runId,
        String type,
        Instant occurredAt,
        String text,
        String error,
        Map<String, Object> data
    ) {
        JdbcRunEvents.append(jdbc, json, notifier, runId, type, occurredAt, text, error, data);
    }

    private AgentRun mapRun(ResultSet resultSet, int rowNumber) throws SQLException {
        long agentVersionValue = resultSet.getLong("agent_version");
        Long agentVersion = resultSet.wasNull() ? null : agentVersionValue;
        return new AgentRun(
            resultSet.getString("run_id"),
            resultSet.getString("session_id"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("external_user_id"),
            resultSet.getString("agent_id"),
            resultSet.getString("input_text"),
            RunStatus.valueOf(resultSet.getString("status")),
            resultSet.getString("reply"),
            resultSet.getString("error"),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "completed_at"),
            readRoles(resultSet.getString("roles_json")),
            agentVersion
        );
    }

    private String writeRoles(Set<String> roles) {
        try {
            return json.writeValueAsString(roles == null ? Set.of() : roles);
        } catch (Exception e) {
            throw new IllegalStateException("Run roles are not JSON-serializable", e);
        }
    }

    private Set<String> readRoles(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        try {
            return Set.copyOf(json.readValue(value, ROLES_TYPE));
        } catch (Exception e) {
            throw new IllegalStateException("Stored run roles are not valid JSON", e);
        }
    }

    private RunEvent mapEvent(ResultSet resultSet, int rowNumber) throws SQLException {
        return new RunEvent(
            resultSet.getString("run_id"),
            resultSet.getLong("sequence"),
            resultSet.getString("type"),
            JdbcValues.instant(resultSet, "occurred_at"),
            resultSet.getString("text"),
            resultSet.getString("error"),
            readData(resultSet.getString("data_json"))
        );
    }

    private String writeData(Map<String, Object> data) {
        if (data == null) {
            return null;
        }
        try {
            return json.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("Run event data is not JSON-serializable", e);
        }
    }

    private Map<String, Object> readData(String value) {
        return JdbcRunEvents.readData(json, value);
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
