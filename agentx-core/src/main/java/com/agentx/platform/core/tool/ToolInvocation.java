package com.agentx.platform.core.tool;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One read-only tool call. {@code callId} is supplied by the runtime for
 * correlation; it is not an authorization token.
 */
public record ToolInvocation(
    String callId,
    String toolName,
    Map<String, Object> arguments,
    ToolInvocationContext context
) {

    public ToolInvocation {
        arguments = arguments == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
    }
}
