package com.agentx.platform.core.runtime;

import reactor.core.publisher.Flux;

/**
 * Replaceable execution engine boundary. An AgentScope adapter or a
 * deterministic local runtime must both satisfy this port; neither is allowed
 * to define the public HTTP protocol.
 */
public interface AgentRuntime {

    Flux<RuntimeOutput> stream(RuntimeRequest request);
}
