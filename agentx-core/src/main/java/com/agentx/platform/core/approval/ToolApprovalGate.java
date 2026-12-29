package com.agentx.platform.core.approval;

import com.agentx.platform.core.tool.ToolInvocation;

/**
 * Blocking gate used by runtime adapters around write tools. A returned status
 * other than APPROVED must prevent invocation of the write tool.
 */
public interface ToolApprovalGate {

    ToolApproval requestApproval(ToolInvocation invocation);

    void complete(String approvalId, boolean success);

    /**
     * Creates the PENDING approval without waiting for a human decision. The
     * durable resume prototype uses this to suspend the run and resume the
     * approved write later from a checkpoint.
     */
    default ToolApproval submitApproval(ToolInvocation invocation) {
        throw new UnsupportedOperationException(
            "This approval gate does not support durable approval suspension");
    }

    default boolean supportsDurableApproval() {
        return false;
    }

    static ToolApprovalGate denyAll() {
        return new ToolApprovalGate() {
            @Override
            public ToolApproval requestApproval(ToolInvocation invocation) {
                throw new IllegalStateException("Write tool approval gate is not configured");
            }

            @Override
            public void complete(String approvalId, boolean success) {
            }
        };
    }
}
