package com.agentx.platform.core.tool;

import com.agentx.platform.core.runtime.AgentRunConfiguration;
import com.agentx.platform.core.runtime.RuntimeRequest;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Applies the published agent version's read-only tool binding after every
 * other authorization layer. A managed run only sees the intersection of its
 * bound tool names and the tools the current provider still authorizes;
 * unmanaged (legacy) runs keep the provider's existing behavior.
 */
public final class ManagedAgentReadOnlyTools implements ReadOnlyToolProvider {

    private final ReadOnlyToolProvider delegate;

    public ManagedAgentReadOnlyTools(ReadOnlyToolProvider delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    public static ReadOnlyToolProvider enforce(ReadOnlyToolProvider delegate) {
        return new ManagedAgentReadOnlyTools(delegate);
    }

    @Override
    public List<ReadOnlyTool> toolsFor(RuntimeRequest request) {
        List<ReadOnlyTool> authorized = delegate.toolsFor(request);
        if (authorized == null) {
            return List.of();
        }
        AgentRunConfiguration configuration =
            request == null ? null : request.agentConfig();
        if (configuration == null) {
            return authorized;
        }
        Set<String> bound = configuration.readOnlyToolNames();
        if (bound == null || bound.isEmpty()) {
            return List.of();
        }
        return authorized.stream()
            .filter(tool -> tool != null
                && tool.descriptor() != null
                && bound.contains(tool.descriptor().name()))
            .toList();
    }
}
