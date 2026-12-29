package com.agentx.platform.core.approval;

import com.agentx.platform.core.runtime.RuntimeRequest;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Creates the minimal checkpoint when a durable approval wait is entered.
 */
public final class ApprovalSuspensionService {

    private final ApprovalCheckpointStore checkpoints;
    private final Clock clock;

    public ApprovalSuspensionService(
        ApprovalCheckpointStore checkpoints,
        Clock clock
    ) {
        this.checkpoints = Objects.requireNonNull(checkpoints, "checkpoints");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ApprovalCheckpoint suspend(RuntimeRequest request, ToolApproval approval) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(approval, "approval");
        if (approval.status() != ToolApprovalStatus.PENDING) {
            throw new IllegalStateException("Only a PENDING approval can suspend a Run");
        }
        if (!approval.runId().equals(request.runId())) {
            throw new IllegalArgumentException("Approval does not belong to this Run");
        }
        Long agentVersion = request.agentConfig() == null
            ? null
            : request.agentConfig().version();
        Instant now = clock.instant();
        ApprovalCheckpoint checkpoint = ApprovalCheckpoint.waiting(
            "acp_" + UUID.randomUUID().toString().replace("-", ""),
            approval.approvalId(),
            request.runId(),
            agentVersion,
            approval.toolCallId(),
            approval.toolName(),
            now);
        checkpoints.createWaiting(checkpoint);
        return checkpoint;
    }
}
