package com.agentx.platform.core.runtime;

import com.agentx.platform.core.approval.ToolApproval;
import reactor.core.publisher.Flux;

/**
 * Replaceable execution engine boundary. An AgentScope adapter or a
 * deterministic local runtime must both satisfy this port; neither is allowed
 * to define the public HTTP protocol.
 */
public interface AgentRuntime {

    Flux<RuntimeOutput> stream(RuntimeRequest request);

    /**
     * Minimal post-approval continuation: execute the already-approved write
     * tool at most once (guarded by the execution ledger) without replaying the
     * original ReAct loop. Runtimes may leave this unsupported; durable resume
     * must then fail closed rather than re-running the whole turn.
     */
    default Flux<RuntimeOutput> resumeApprovedWrite(
        RuntimeRequest request,
        ToolApproval approval
    ) {
        return Flux.error(new UnsupportedOperationException(
            "This runtime does not support approved write continuation"));
    }

    /**
     * Best-effort cooperative interrupt for an in-flight run executing on this
     * instance. Implementations without an interruptible engine may keep the
     * default no-op; subscribers cancelling the Flux remain the primary signal.
     */
    default void interrupt(String runId) {
    }
}
