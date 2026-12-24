package com.agentx.platform.core.runtime;

import reactor.core.publisher.Flux;

/**
 * Replaceable execution engine boundary. An AgentScope adapter or a
 * deterministic local runtime must both satisfy this port; neither is allowed
 * to define the public HTTP protocol.
 */
public interface AgentRuntime {

    Flux<RuntimeOutput> stream(RuntimeRequest request);

    /**
     * Best-effort cooperative interrupt for an in-flight run executing on this
     * instance. Implementations without an interruptible engine may keep the
     * default no-op; subscribers cancelling the Flux remain the primary signal.
     */
    default void interrupt(String runId) {
    }
}
