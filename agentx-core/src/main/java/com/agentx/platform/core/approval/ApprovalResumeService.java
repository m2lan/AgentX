package com.agentx.platform.core.approval;

import com.agentx.platform.core.agent.AgentCatalog;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.execution.WriteExecutionLedger;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.runtime.AgentRunConfiguration;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.protocol.RunEventTypes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Worker-side continuation for durable approval checkpoints.
 *
 * <p>It never replays the original ReAct turn: it verifies the checkpoint's
 * approval and Run, checks the write execution ledger, and either finalizes
 * from the existing ledger result or asks the runtime to execute the single
 * already-approved write. A successful or unknown ledger row is never sent
 * back to a write tool.</p>
 */
public final class ApprovalResumeService {

    private static final Duration DEFAULT_CONTINUATION_TIMEOUT = Duration.ofMinutes(5);

    private final ApprovalCheckpointStore checkpoints;
    private final ToolApprovalStore approvals;
    private final WriteExecutionLedger executions;
    private final RunStore runs;
    private final SessionService sessions;
    private final AgentCatalog agents;
    private final AgentRuntime runtime;
    private final Clock clock;

    public ApprovalResumeService(
        ApprovalCheckpointStore checkpoints,
        ToolApprovalStore approvals,
        WriteExecutionLedger executions,
        RunStore runs,
        SessionService sessions,
        AgentCatalog agents,
        AgentRuntime runtime,
        Clock clock
    ) {
        this.checkpoints = Objects.requireNonNull(checkpoints, "checkpoints");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.runs = Objects.requireNonNull(runs, "runs");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.agents = Objects.requireNonNull(agents, "agents");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public List<ApprovalCheckpoint> findResumable(int limit) {
        if (limit < 1) {
            return List.of();
        }
        return checkpoints.findResumable(clock.instant(), limit);
    }

    public Optional<ApprovalCheckpoint> claim(
        String checkpointId,
        String workerId,
        Instant runLeaseExpiresAt
    ) {
        return checkpoints.claimResumable(
            checkpointId, workerId, clock.instant(), runLeaseExpiresAt);
    }

    /**
     * Continues a checkpoint that this worker has claimed. The Run lease was
     * taken over by the claim transaction and is required for every public
     * event/terminal write below.
     */
    public AgentRun executeClaimed(ApprovalCheckpoint claimed, String workerId) {
        Objects.requireNonNull(claimed, "claimed");
        ApprovalCheckpoint current = checkpoints.findById(claimed.checkpointId())
            .orElseThrow(() -> PlatformException.notFound("Approval checkpoint not found"));
        if (current.status() != ApprovalCheckpointStatus.CLAIMED
            || !workerId.equals(current.claimedBy())) {
            throw new PlatformException(
                PlatformException.Code.CONFLICT,
                "Approval checkpoint is not claimed by this worker");
        }
        AgentRun run = runs.findById(current.runId())
            .orElseThrow(() -> PlatformException.notFound("Run not found"));
        if (run.status() != RunStatus.RUNNING) {
            checkpoints.complete(current.checkpointId(), null, clock.instant());
            return run;
        }
        ToolApproval approval = approvals.findById(current.approvalId())
            .orElseThrow(() -> PlatformException.notFound("Approval not found"));
        if (approval.status() != ToolApprovalStatus.APPROVED) {
            String error = approvalError(approval.status());
            AgentRun terminal = runs.fail(
                run.runId(), workerId, null, error, clock.instant());
            checkpoints.complete(current.checkpointId(), null, clock.instant());
            return terminal;
        }

        Optional<WriteExecutionRecord> existing =
            executions.findByApprovalId(approval.approvalId());
        if (existing.isPresent()) {
            return finalizeExisting(current, run, workerId, existing.get(), terminalToolName(approval));
        }

        RuntimeRequest request;
        try {
            request = runtimeRequest(run, current);
        } catch (RuntimeException unavailable) {
            AgentRun failed = runs.fail(
                run.runId(), workerId, null,
                "Agent configuration is not available", clock.instant());
            checkpoints.complete(current.checkpointId(), null, clock.instant());
            return failed;
        }

        StringBuilder reply = new StringBuilder();
        try {
            runtime.resumeApprovedWrite(request, approval)
                .timeout(DEFAULT_CONTINUATION_TIMEOUT)
                .doOnNext(output -> {
                    if (output instanceof RuntimeOutput.TextDelta delta
                        && delta.text() != null && !delta.text().isEmpty()) {
                        reply.append(delta.text());
                    } else if (output instanceof RuntimeOutput.ToolCallCompleted completed) {
                        runs.appendToolEvent(
                            run.runId(), workerId, RunEventTypes.TOOL_CALL_COMPLETED,
                            completed.toolCallId(), completed.toolName(), null,
                            clock.instant());
                    } else if (output instanceof RuntimeOutput.ToolCallFailed failed) {
                        runs.appendToolEvent(
                            run.runId(), workerId, RunEventTypes.TOOL_CALL_FAILED,
                            failed.toolCallId(), failed.toolName(),
                            "Tool call failed", clock.instant());
                    }
                })
                .blockLast();
        } catch (RuntimeException continuationFailure) {
            return failAfterContinuationFailure(current, run, workerId, reply.toString());
        }
        if (reply.length() == 0) {
            return finalizeExisting(
                current, run, workerId,
                executions.findByApprovalId(approval.approvalId()).orElse(null),
                approval.toolName());
        }
        Optional<WriteExecutionRecord> settled =
            executions.findByApprovalId(approval.approvalId());
        if (settled.isPresent()
            && settled.get().status() == WriteExecutionStatus.EXECUTING) {
            settled = Optional.of(executions.finishUnknown(
                settled.get().executionId(), ToolFailureKind.EXECUTION_ERROR, null));
        }
        boolean succeeded = settled.isPresent()
            && (settled.get().status() == WriteExecutionStatus.SUCCEEDED
                || settled.get().status() == WriteExecutionStatus.RESOLVED_SUCCEEDED);
        AgentRun terminal;
        if (succeeded) {
            try {
                runs.appendMessageDelta(
                    run.runId(), workerId, reply.toString(), clock.instant());
                terminal = runs.succeed(
                    run.runId(), workerId, reply.toString(), clock.instant());
            } catch (PlatformException conflict) {
                terminal = runs.findById(run.runId()).orElse(run);
            }
        } else {
            String error = settled.isPresent()
                && settled.get().status() == WriteExecutionStatus.FAILED
                ? "Write tool failed"
                : "Write outcome is unknown; manual reconciliation is required";
            terminal = runs.fail(
                run.runId(), workerId, reply.toString(), error, clock.instant());
        }
        checkpoints.complete(
            current.checkpointId(),
            settled.map(WriteExecutionRecord::receiptDigest)
                .orElse(null),
            clock.instant());
        return terminal;
    }

    private AgentRun finalizeExisting(
        ApprovalCheckpoint checkpoint,
        AgentRun run,
        String workerId,
        WriteExecutionRecord execution,
        String toolName
    ) {
        if (execution == null) {
            AgentRun failed = runs.fail(
                run.runId(), workerId, null,
                "Approved write did not produce an execution record", clock.instant());
            checkpoints.complete(checkpoint.checkpointId(), null, clock.instant());
            return failed;
        }
        WriteExecutionRecord settled = execution;
        if (execution.status() == WriteExecutionStatus.EXECUTING) {
            settled = executions.finishUnknown(
                execution.executionId(), ToolFailureKind.EXECUTION_ERROR, null);
        }
        boolean succeeded = settled.status() == WriteExecutionStatus.SUCCEEDED
            || settled.status() == WriteExecutionStatus.RESOLVED_SUCCEEDED;
        String summary = summary(toolName, settled);
        AgentRun terminal;
        if (succeeded) {
            appendToolEventSafely(run.runId(), workerId, RunEventTypes.TOOL_CALL_COMPLETED,
                settled.toolCallId(), toolName, null);
            runs.appendMessageDelta(run.runId(), workerId, summary, clock.instant());
            terminal = runs.succeed(
                run.runId(), workerId, summary, clock.instant());
        } else {
            appendToolEventSafely(run.runId(), workerId, RunEventTypes.TOOL_CALL_FAILED,
                settled.toolCallId(), toolName, "Tool call failed");
            String error = settled.status() == WriteExecutionStatus.UNKNOWN_OUTCOME
                || settled.status() == WriteExecutionStatus.RESOLVED_FAILED
                ? "Write outcome is unknown; manual reconciliation is required"
                : "Write tool failed";
            if (settled.status() == WriteExecutionStatus.PENDING_EXECUTION) {
                error = "Write execution was not claimed; manual reconciliation is required";
            }
            terminal = runs.fail(run.runId(), workerId, summary, error, clock.instant());
        }
        checkpoints.complete(
            checkpoint.checkpointId(), settled.receiptDigest(), clock.instant());
        return terminal;
    }

    private AgentRun failAfterContinuationFailure(
        ApprovalCheckpoint checkpoint,
        AgentRun run,
        String workerId,
        String partialReply
    ) {
        Optional<WriteExecutionRecord> execution =
            executions.findByApprovalId(checkpoint.approvalId());
        String error = "Approved write continuation failed";
        if (execution.isPresent()
            && execution.get().status() == WriteExecutionStatus.EXECUTING) {
            executions.finishUnknown(
                execution.get().executionId(), ToolFailureKind.EXECUTION_ERROR, null);
            error = "Write outcome is unknown; manual reconciliation is required";
        }
        AgentRun failed;
        try {
            failed = runs.fail(
                run.runId(), workerId, partialReply.isEmpty() ? null : partialReply,
                error, clock.instant());
        } catch (PlatformException conflict) {
            failed = runs.findById(run.runId()).orElse(run);
        }
        checkpoints.complete(
            checkpoint.checkpointId(),
            execution.map(WriteExecutionRecord::receiptDigest).orElse(null),
            clock.instant());
        return failed;
    }

    private RuntimeRequest runtimeRequest(AgentRun run, ApprovalCheckpoint checkpoint) {
        AgentSession session = sessions.requireExisting(run.sessionId());
        AgentRunConfiguration agentConfig = null;
        if (run.agentVersion() != null) {
            agentConfig = agents.findVersion(
                    run.tenantId(), run.workspaceId(), run.agentId(), run.agentVersion())
                .orElse(null);
            if (agentConfig == null) {
                throw new IllegalStateException("Pinned agent version is unavailable");
            }
        }
        return new RuntimeRequest(
            run.runId(),
            run.sessionId(),
            run.tenantId(),
            run.workspaceId(),
            run.externalUserId(),
            run.agentId(),
            run.input(),
            session.context(),
            List.of(),
            run.roles(),
            agentConfig
        );
    }

    private void appendToolEventSafely(
        String runId,
        String workerId,
        String eventType,
        String toolCallId,
        String toolName,
        String error
    ) {
        try {
            runs.appendToolEvent(
                runId, workerId, eventType, toolCallId, toolName, error, clock.instant());
        } catch (RuntimeException ignored) {
            // The terminal transition below will still fail closed if the lease
            // was lost; this event is advisory for the public timeline.
        }
    }

    private static String terminalToolName(ToolApproval approval) {
        return approval.toolName();
    }

    private static String approvalError(ToolApprovalStatus status) {
        return switch (status) {
            case REJECTED -> "Write tool approval was rejected";
            case EXPIRED -> "Write tool approval expired";
            case CANCELLED -> "Write tool approval was cancelled";
            default -> "Write tool approval was not approved";
        };
    }

    private static String summary(String toolName, WriteExecutionRecord execution) {
        if (execution.status() == WriteExecutionStatus.SUCCEEDED
            || execution.status() == WriteExecutionStatus.RESOLVED_SUCCEEDED) {
            return "Approved write tool " + toolName + " completed (execution "
                + execution.executionId() + ").";
        }
        if (execution.status() == WriteExecutionStatus.UNKNOWN_OUTCOME) {
            return "Approved write tool " + toolName
                + " has an unknown outcome and requires manual reconciliation (execution "
                + execution.executionId() + ").";
        }
        if (execution.status() == WriteExecutionStatus.FAILED
            || execution.status() == WriteExecutionStatus.RESOLVED_FAILED) {
            return "Approved write tool " + toolName + " reported a definitive failure (execution "
                + execution.executionId() + ").";
        }
        return "Approved write tool " + toolName + " requires manual reconciliation (execution "
            + execution.executionId() + ").";
    }
}
