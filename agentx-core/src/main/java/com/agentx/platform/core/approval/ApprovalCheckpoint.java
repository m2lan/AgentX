package com.agentx.platform.core.approval;

import java.time.Instant;
import java.util.Objects;

/**
 * Minimal durable context needed to continue one approved write call.
 *
 * <p>The row never contains model reasoning, raw tool arguments, credentials,
 * request headers or a serialized framework agent. It stores only the
 * identifiers and pinned agent version required to locate the approval, Run,
 * tool name/call and a digest of the eventual safe result.</p>
 */
public record ApprovalCheckpoint(
    String checkpointId,
    String approvalId,
    String runId,
    Long agentVersion,
    String toolCallId,
    String toolName,
    ApprovalCheckpointStatus status,
    String confirmedResultDigest,
    int attempts,
    String claimedBy,
    Instant createdAt,
    Instant updatedAt,
    Instant completedAt
) {

    public ApprovalCheckpoint {
        requireText(checkpointId, "checkpointId");
        requireText(approvalId, "approvalId");
        requireText(runId, "runId");
        requireText(toolCallId, "toolCallId");
        requireText(toolName, "toolName");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (attempts < 0) {
            throw new IllegalArgumentException("attempts must not be negative");
        }
        if ((status == ApprovalCheckpointStatus.COMPLETED
            || status == ApprovalCheckpointStatus.CANCELLED) && completedAt == null) {
            throw new IllegalArgumentException(status + " requires completedAt");
        }
    }

    public static ApprovalCheckpoint waiting(
        String checkpointId,
        String approvalId,
        String runId,
        Long agentVersion,
        String toolCallId,
        String toolName,
        Instant now
    ) {
        return new ApprovalCheckpoint(
            checkpointId, approvalId, runId, agentVersion, toolCallId, toolName,
            ApprovalCheckpointStatus.WAITING_APPROVAL, null, 0, null, now, now, null);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
