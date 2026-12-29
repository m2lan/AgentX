package com.agentx.platform.core.approval;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Port for durable write-tool approvals.
 *
 * <p>Decision/expiry/cancel methods are conditional state transitions. When a
 * transition does not apply because another actor changed the row first, the
 * methods return the current row so callers can report an idempotent result or
 * a conflict without a lost-update race.</p>
 *
 * <p>Implementations must persist the corresponding public run events in the
 * same transaction as a state change that actually occurred:
 * {@code approval.requested} for a newly created PENDING row, and
 * {@code approval.decided} (including cancellations caused by run termination)
 * whenever PENDING moves to another status. Event payloads carry identifiers,
 * tool name and status only, never arguments. Conditional no-ops must not emit
 * duplicate events.</p>
 */
public interface ToolApprovalStore {

    /**
     * Inserts a PENDING approval only while its run is RUNNING with a live
     * lease. Throws a conflict PlatformException when the run is not active.
     */
    void createPending(ToolApproval approval, Instant now);

    Optional<ToolApproval> findById(String approvalId);

    List<ToolApproval> findByRun(String runId);

    /**
     * Returns PENDING approvals for RUNNING runs in one tenant/workspace/agent
     * scope, excluding runs owned by {@code excludeExternalUserId}, oldest
     * first by {@code (created_at, approval_id)}. The optional tool-name and
     * request-owner filters only narrow that same queue; when {@code after} is
     * present only rows strictly after that keyset position are returned. The
     * limit is applied by the store.
     */
    List<ToolApproval> findPendingForApprover(
        String tenantId,
        String workspaceId,
        String agentId,
        String excludeExternalUserId,
        String toolName,
        String externalUserId,
        PendingApprovalCursor after,
        int limit
    );

    ToolApproval decide(
        String approvalId,
        ToolApprovalStatus decision,
        String decidedBy,
        Instant decidedAt
    );

    /**
     * Same transition as decide, optionally persisting the caller's bounded
     * decision reason. Legacy stores may ignore the reason via this default.
     */
    default ToolApproval decideWithReason(
        String approvalId,
        ToolApprovalStatus decision,
        String decidedBy,
        Instant decidedAt,
        String reason
    ) {
        return decide(approvalId, decision, decidedBy, decidedAt);
    }

    /**
     * Whether this store can durably count distinct approval votes before
     * transitioning PENDING to APPROVED. Legacy/in-memory stores may keep the
     * default false and use the single-decision path only.
     */
    default boolean supportsApprovalQuorum() {
        return false;
    }

    /**
     * Records one distinct approver vote and atomically transitions PENDING to
     * APPROVED only when the vote count reaches {@code requiredApprovals}.
     * Duplicate votes from the same external user are idempotent and no-op.
     * A final transition must append the existing approval.decided event in
     * the same transaction. {@code runActive} is false when the parent run was
     * not RUNNING with a live lease at decision time.
     */
    default QuorumApproval approveWithQuorum(
        String approvalId,
        String approverExternalUserId,
        int requiredApprovals,
        Instant decidedAt
    ) {
        return approveWithQuorum(
            approvalId, approverExternalUserId, requiredApprovals, decidedAt, null);
    }

    /**
     * Same as the four-argument quorum decision, optionally attaching this
     * approver's reason to the vote and final decision.
     */
    default QuorumApproval approveWithQuorum(
        String approvalId,
        String approverExternalUserId,
        int requiredApprovals,
        Instant decidedAt,
        String reason
    ) {
        throw new UnsupportedOperationException(
            "This approval store does not support approval quorum");
    }

    /**
     * Number of distinct recorded approval votes for an approval.
     */
    default int approvalCount(String approvalId) {
        return 0;
    }

    /**
     * Lists quorum votes for an approval. Stores without quorum support
     * normally return an empty list.
     */
    default List<ApprovalVote> votes(String approvalId) {
        return List.of();
    }

    ToolApproval expire(String approvalId, Instant expiredAt);

    /**
     * Atomically expires PENDING approvals created at or before {@code cutoff}.
     * Every row transition is fenced by a conditional UPDATE
     * ({@code status = 'PENDING' AND created_at <= cutoff}); only the winner of
     * that transition appends the public {@code approval.decided} event.
     * Implementations scan at most {@code limit} rows and never use
     * {@code SELECT ... FOR UPDATE}.
     *
     * @return the approvals actually moved to EXPIRED by this call, oldest first
     */
    default List<ToolApproval> expirePendingBefore(
        Instant cutoff,
        Instant expiredAt,
        int limit
    ) {
        return List.of();
    }

    ToolApproval cancel(String approvalId, Instant cancelledAt);

    ToolApproval complete(String approvalId, boolean success, Instant completedAt);

    /**
     * Redacts {@code arguments} of terminal approvals (never PENDING or
     * APPROVED) whose terminal timestamp is older than {@code cutoff}. The audit
     * row itself is retained and returned with an empty argument map.
     *
     * @return number of approval rows redacted
     */
    default int redactTerminalArgumentsBefore(Instant cutoff) {
        return 0;
    }

    record QuorumApproval(
        ToolApproval approval,
        int approvalsReceived,
        boolean runActive
    ) {
    }
}
