package com.agentx.platform.core.runtime;

/**
 * Output emitted by an agent runtime. This is the narrow port the platform
 * owns; framework event types must be adapted before crossing it.
 */
public sealed interface RuntimeOutput permits
    RuntimeOutput.TextDelta,
    RuntimeOutput.ToolCallStarted,
    RuntimeOutput.ToolCallCompleted,
    RuntimeOutput.ToolCallFailed,
    RuntimeOutput.ApprovalSuspended,
    ModelUsage {

    record TextDelta(String text) implements RuntimeOutput {
    }

    record ToolCallStarted(String toolCallId, String toolName) implements RuntimeOutput {
    }

    record ToolCallCompleted(String toolCallId, String toolName) implements RuntimeOutput {
    }

    record ToolCallFailed(String toolCallId, String toolName) implements RuntimeOutput {
    }

    /**
     * Internal runtime signal that a write tool created a PENDING approval and
     * the run should stop without a tool result. It is never written as a
     * public run event or included in conversation history.
     */
    record ApprovalSuspended(String approvalId, String toolCallId, String toolName)
        implements RuntimeOutput {
    }
}
