package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JDBC implementation of the run aggregate.
 *
 * <p>Every method that writes a run transition or event runs in a transaction.
 * State transitions acquire a row lock with SELECT ... FOR UPDATE and are
 * guarded by the expected status; event sequence allocation happens while the
 * same run row is locked.</p>
 */
public final class JdbcRunStore implements RunStore {

    private static final String RUN_COLUMNS = """
        run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
        input_text, status, reply, error, created_at, completed_at
        """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final RowMapper<AgentRun> runMapper = this::mapRun;
    private final RowMapper<RunEvent> eventMapper = this::mapEvent;

    public JdbcRunStore(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Override
    public AgentRun create(AgentRun queuedRun) {
        if (queuedRun.status() != RunStatus.QUEUED) {
            throw PlatformException.invalid("A new run must be queued");
        }
        return transactions.execute(status -> {
            jdbc.update(
                """
                    INSERT INTO agentx_run
                        (run_id, session_id, tenant_id, workspace_id, external_user_id,
                         agent_id, input_text, status, reply, error, created_at, completed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
                JdbcValues.timestamp(queuedRun.completedAt())
            );
            appendEvent(queuedRun.runId(), RunEventTypes.RUN_QUEUED,
                queuedRun.createdAt(), null, null);
            return queuedRun;
        });
    }

    @Override
    public AgentRun markRunning(String runId, Instant startedAt) {
        return transactions.execute(status -> {
            AgentRun run = requireLocked(runId);
            if (run.status() != RunStatus.QUEUED) {
                throw conflict("Run can only start from queued");
            }
            int updated = jdbc.update(
                "UPDATE agentx_run SET status = ? WHERE run_id = ? AND status = ?",
                RunStatus.RUNNING.name(), runId, RunStatus.QUEUED.name()
            );
            if (updated != 1) {
                throw conflict("Run was updated concurrently");
            }
            appendEvent(runId, RunEventTypes.RUN_STARTED, startedAt, null, null);
            return run.withStatus(RunStatus.RUNNING, null, null, null);
        });
    }

    @Override
    public void appendMessageDelta(String runId, String text, Instant occurredAt) {
        transactions.executeWithoutResult(status -> {
            AgentRun run = requireLocked(runId);
            if (run.status() != RunStatus.RUNNING) {
                throw conflict("Message deltas are only accepted while running");
            }
            appendEvent(runId, RunEventTypes.MESSAGE_DELTA, occurredAt, text, null);
        });
    }

    @Override
    public AgentRun succeed(String runId, String reply, Instant completedAt) {
        return terminalTransition(runId, RunStatus.SUCCEEDED, reply, null, completedAt);
    }

    @Override
    public AgentRun fail(String runId, String reply, String error, Instant completedAt) {
        return terminalTransition(runId, RunStatus.FAILED, reply, error, completedAt);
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
                SELECT run_id, sequence, type, occurred_at, text, error
                FROM agentx_run_event
                WHERE run_id = ?
                ORDER BY sequence
                """,
            eventMapper,
            runId
        );
    }

    private AgentRun terminalTransition(
        String runId,
        RunStatus target,
        String reply,
        String error,
        Instant completedAt
    ) {
        return transactions.execute(status -> {
            AgentRun run = requireLocked(runId);
            if (run.status() != RunStatus.RUNNING) {
                throw conflict("Run can only finish from running");
            }
            int updated = jdbc.update(
                """
                    UPDATE agentx_run
                    SET status = ?, reply = ?, error = ?, completed_at = ?
                    WHERE run_id = ? AND status = ?
                    """,
                target.name(), reply, error, JdbcValues.timestamp(completedAt),
                runId, RunStatus.RUNNING.name()
            );
            if (updated != 1) {
                throw conflict("Run was updated concurrently");
            }
            String eventType = target == RunStatus.SUCCEEDED
                ? RunEventTypes.RUN_COMPLETED
                : RunEventTypes.RUN_FAILED;
            appendEvent(runId, eventType, completedAt,
                target == RunStatus.SUCCEEDED ? reply : null, error);
            return run.withStatus(target, reply, error, completedAt);
        });
    }

    private AgentRun requireLocked(String runId) {
        Optional<AgentRun> run = jdbc.query(
            "SELECT " + RUN_COLUMNS + " FROM agentx_run WHERE run_id = ? FOR UPDATE",
            runMapper,
            runId
        ).stream().findFirst();
        return run.orElseThrow(() -> PlatformException.notFound("Run not found"));
    }

    private void appendEvent(
        String runId,
        String type,
        Instant occurredAt,
        String text,
        String error
    ) {
        Long sequence = jdbc.queryForObject(
            "SELECT COALESCE(MAX(sequence), 0) + 1 FROM agentx_run_event WHERE run_id = ?",
            Long.class,
            runId
        );
        jdbc.update(
            """
                INSERT INTO agentx_run_event
                    (run_id, sequence, type, occurred_at, text, error)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
            runId, sequence, type, JdbcValues.timestamp(occurredAt), text, error
        );
    }

    private AgentRun mapRun(ResultSet resultSet, int rowNumber) throws SQLException {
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
            JdbcValues.instant(resultSet, "completed_at")
        );
    }

    private RunEvent mapEvent(ResultSet resultSet, int rowNumber) throws SQLException {
        return new RunEvent(
            resultSet.getString("run_id"),
            resultSet.getLong("sequence"),
            resultSet.getString("type"),
            JdbcValues.instant(resultSet, "occurred_at"),
            resultSet.getString("text"),
            resultSet.getString("error")
        );
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
