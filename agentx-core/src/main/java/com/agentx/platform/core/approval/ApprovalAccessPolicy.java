package com.agentx.platform.core.approval;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;

import java.util.Objects;

/**
 * Who may inspect and decide write-tool approvals.
 *
 * <p>An owner can always inspect approvals. A principal carrying the host-issued
 * {@code approver} role may inspect and decide approvals for runs in the same
 * tenant, workspace and agent. When independent approval is required, the run
 * owner — even if that user also has the approver role — cannot decide their own
 * approval.</p>
 */
public final class ApprovalAccessPolicy {

    public static final String APPROVER_ROLE = "approver";

    private final boolean requireIndependentApprover;

    public ApprovalAccessPolicy(boolean requireIndependentApprover) {
        this.requireIndependentApprover = requireIndependentApprover;
    }

    public boolean requireIndependentApprover() {
        return requireIndependentApprover;
    }

    public boolean isOwner(Principal principal, AgentRun run) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(run, "run");
        return run.tenantId().equals(principal.tenantId())
            && run.workspaceId().equals(principal.workspaceId())
            && run.externalUserId().equals(principal.externalUserId())
            && run.agentId().equals(principal.agentId());
    }

    public boolean isScopedApprover(Principal principal, AgentRun run) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(run, "run");
        return hasApproverRole(principal)
            && run.tenantId().equals(principal.tenantId())
            && run.workspaceId().equals(principal.workspaceId())
            && run.agentId().equals(principal.agentId());
    }

    public boolean hasApproverRole(Principal principal) {
        return Objects.requireNonNull(principal, "principal").roles().contains(APPROVER_ROLE);
    }

    public boolean mayView(Principal principal, AgentRun run) {
        return isOwner(principal, run) || isScopedApprover(principal, run);
    }

    public boolean mayDecide(Principal principal, AgentRun run) {
        if (isOwner(principal, run)) {
            return !requireIndependentApprover;
        }
        return isScopedApprover(principal, run);
    }
}
