package com.agentx.platform.core.approval;

import com.agentx.platform.core.tool.ToolInvocation;

/**
 * Blocking gate used by runtime adapters around write tools. A returned status
 * other than APPROVED must prevent invocation of the write tool.
 */
public interface ToolApprovalGate {

    ToolApproval requestApproval(ToolInvocation invocation);

    void complete(String approvalId, boolean success);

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
