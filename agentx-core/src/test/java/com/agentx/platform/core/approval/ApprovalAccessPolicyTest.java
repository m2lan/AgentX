package com.agentx.platform.core.approval;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApprovalAccessPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-24T03:00:00Z");
    private static final AgentRun ALICES_RUN = new AgentRun(
        "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1",
        "refund", RunStatus.RUNNING, null, null, NOW, null);

    @Test
    void ownerCanViewAndDecideWhenIndependentApprovalIsNotRequired() {
        ApprovalAccessPolicy policy = new ApprovalAccessPolicy(false);
        Principal alice = principal("tenant-a", "workspace-1", "alice", "agent-1");

        assertTrue(policy.isOwner(alice, ALICES_RUN));
        assertTrue(policy.mayView(alice, ALICES_RUN));
        assertTrue(policy.mayDecide(alice, ALICES_RUN));
        assertFalse(policy.isScopedApprover(alice, ALICES_RUN));
    }

    @Test
    void scopedApproverWithADifferentUserCanViewAndDecide() {
        ApprovalAccessPolicy policy = new ApprovalAccessPolicy(true);
        Principal bob = principal("tenant-a", "workspace-1", "bob", "agent-1", "approver");

        assertTrue(policy.isScopedApprover(bob, ALICES_RUN));
        assertTrue(policy.mayView(bob, ALICES_RUN));
        assertTrue(policy.mayDecide(bob, ALICES_RUN));
    }

    @Test
    void unrelatedUserAndApproverInAnotherScopeAreDenied() {
        ApprovalAccessPolicy policy = new ApprovalAccessPolicy(true);

        assertFalse(policy.mayView(
            principal("tenant-a", "workspace-1", "carol", "agent-1"), ALICES_RUN));
        assertFalse(policy.mayDecide(
            principal("tenant-a", "workspace-1", "carol", "agent-1"), ALICES_RUN));
        assertFalse(policy.mayView(principal(
            "tenant-a", "workspace-1", "bob", "agent-1", "auditor"), ALICES_RUN));
        assertFalse(policy.mayView(principal(
            "tenant-b", "workspace-1", "bob", "agent-1", "approver"), ALICES_RUN));
        assertFalse(policy.mayView(principal(
            "tenant-a", "workspace-2", "bob", "agent-1", "approver"), ALICES_RUN));
        assertFalse(policy.mayView(principal(
            "tenant-a", "workspace-1", "bob", "agent-2", "approver"), ALICES_RUN));
        assertFalse(policy.mayDecide(principal(
            "tenant-a", "workspace-1", "bob", "agent-2", "approver"), ALICES_RUN));
    }

    @Test
    void independentModeLetsTheOwnerViewButBlocksSelfApprovalEvenWithTheRole() {
        ApprovalAccessPolicy policy = new ApprovalAccessPolicy(true);
        Principal alice = principal("tenant-a", "workspace-1", "alice", "agent-1");
        Principal aliceWithApproverRole =
            principal("tenant-a", "workspace-1", "alice", "agent-1", "approver");

        assertTrue(policy.mayView(alice, ALICES_RUN));
        assertFalse(policy.mayDecide(alice, ALICES_RUN));
        assertTrue(policy.mayView(aliceWithApproverRole, ALICES_RUN));
        assertFalse(policy.mayDecide(aliceWithApproverRole, ALICES_RUN));
        assertTrue(policy.requireIndependentApprover());
    }

    private static Principal principal(
        String tenantId,
        String workspaceId,
        String user,
        String agentId,
        String... roles
    ) {
        return new Principal(
            tenantId, workspaceId, user, agentId, "embed", NOW.plusSeconds(600), Set.of(roles));
    }
}
