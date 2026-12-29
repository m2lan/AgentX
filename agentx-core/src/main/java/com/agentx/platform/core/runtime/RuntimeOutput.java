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
    RuntimeOutput.RetrievalCompleted,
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

    /**
     * Internal signal emitted immediately after a controlled read-only
     * retrieval tool completes. Citations contain only locating metadata and
     * bounded plain-text excerpts.
     */
    record RetrievalCompleted(
        String toolCallId,
        java.util.List<RetrievalCitation> citations
    ) implements RuntimeOutput {
        public RetrievalCompleted {
            citations = citations == null ? java.util.List.of()
                : java.util.List.copyOf(citations);
        }
    }
}
