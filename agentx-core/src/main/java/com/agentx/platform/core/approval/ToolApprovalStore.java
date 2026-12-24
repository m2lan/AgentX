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
 */
public interface ToolApprovalStore {

    /**
     * Inserts a PENDING approval only while its run is RUNNING with a live
     * lease. Throws a conflict PlatformException when the run is not active.
     */
    void createPending(ToolApproval approval, Instant now);

    Optional<ToolApproval> findById(String approvalId);

    List<ToolApproval> findByRun(String runId);

    ToolApproval decide(
        String approvalId,
        ToolApprovalStatus decision,
        String decidedBy,
        Instant decidedAt
    );

    ToolApproval expire(String approvalId, Instant expiredAt);

    ToolApproval cancel(String approvalId, Instant cancelledAt);

    ToolApproval complete(String approvalId, boolean success, Instant completedAt);
}
