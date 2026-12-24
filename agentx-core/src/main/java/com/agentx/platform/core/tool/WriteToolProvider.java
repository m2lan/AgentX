package com.agentx.platform.core.tool;

import com.agentx.platform.core.runtime.RuntimeRequest;

import java.util.List;

/**
 * Per-run authorization boundary for write tools. Only tools returned by the
 * authenticated run's provider may reach the approval gate.
 */
@FunctionalInterface
public interface WriteToolProvider {

    List<WriteTool> toolsFor(RuntimeRequest request);

    static WriteToolProvider none() {
        return request -> List.of();
    }
}
