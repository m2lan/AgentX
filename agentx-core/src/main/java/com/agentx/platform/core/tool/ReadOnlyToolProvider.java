package com.agentx.platform.core.tool;

import com.agentx.platform.core.runtime.RuntimeRequest;

import java.util.List;

/**
 * Per-run authorization boundary for tools.
 *
 * <p>The provider must return only tools the authenticated subject may use for
 * this run. The runtime adapter trusts this result; it does not attempt to
 * grant access based on model arguments or prompt content.</p>
 */
@FunctionalInterface
public interface ReadOnlyToolProvider {

    List<ReadOnlyTool> toolsFor(RuntimeRequest request);

    static ReadOnlyToolProvider none() {
        return request -> List.of();
    }
}
