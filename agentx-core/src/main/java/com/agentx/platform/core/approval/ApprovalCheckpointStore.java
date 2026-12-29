package com.agentx.platform.core.approval;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Durable suspension checkpoints for approved write continuation.
 *
 * <p>Claiming is a conditional update fenced by the Run's lease. The worker
 * takes over the Run lease in the same transaction as marking the checkpoint
 * CLAIMED, so two replicas can never continue the same approval at once. No
 * {@code SELECT ... FOR UPDATE} is used.</p>
 */
public interface ApprovalCheckpointStore {

    void createWaiting(ApprovalCheckpoint checkpoint);

    Optional<ApprovalCheckpoint> findById(String checkpointId);

    Optional<ApprovalCheckpoint> findByApprovalId(String approvalId);

    /**
     * Returns checkpoints whose Run is RUNNING, whose approval has a final
     * decision (approved or one of rejected/expired/cancelled), and whose Run
     * lease is absent or expired. Rows are ordered oldest first.
     */
    List<ApprovalCheckpoint> findResumable(Instant now, int limit);

    /**
     * Conditionally marks a checkpoint CLAIMED and takes over the Run lease.
     * The approval must have left PENDING and the Run lease must be absent or
     * expired. Returns empty when another worker won or prerequisites changed.
     */
    Optional<ApprovalCheckpoint> claimResumable(
        String checkpointId,
        String workerId,
        Instant now,
        Instant runLeaseExpiresAt
    );

    /**
     * Marks a CLAIMED checkpoint COMPLETED with a safe result digest, if still
     * CLAIMED. A conditional no-op leaves the current row available for audit.
     */
    ApprovalCheckpoint complete(
        String checkpointId,
        String confirmedResultDigest,
        Instant completedAt
    );

    /**
     * Marks an unclaimed checkpoint CANCELLED, if not already terminal.
     */
    ApprovalCheckpoint cancel(String checkpointId, Instant cancelledAt);

    /**
     * Converges checkpoints left active after their Run already reached a
     * terminal state. WAITING_APPROVAL rows become CANCELLED and CLAIMED rows
     * become COMPLETED, each with a conditional UPDATE that requires the Run to
     * still be terminal. The terminal Run itself is never modified.
     *
     * @return number of checkpoint rows converged by this call
     */
    default int reconcileTerminalRuns(Instant now, int limit) {
        return 0;
    }
}
