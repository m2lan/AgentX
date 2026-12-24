package com.agentx.platform.core.tool;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One tool call. {@code callId} is supplied by the runtime for correlation; it
 * is not an authorization token. For approved write calls the platform fills
 * {@code idempotencyKey} with a value derived from the durable approval record
 * so host implementations can deduplicate external side effects.
 */
public record ToolInvocation(
    String callId,
    String toolName,
    Map<String, Object> arguments,
    ToolInvocationContext context,
    String idempotencyKey
) {

    public ToolInvocation {
        arguments = arguments == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        if (idempotencyKey != null && idempotencyKey.isBlank()) {
            idempotencyKey = null;
        }
    }

    public ToolInvocation(
        String callId,
        String toolName,
        Map<String, Object> arguments,
        ToolInvocationContext context
    ) {
        this(callId, toolName, arguments, context, null);
    }

    public ToolInvocation withIdempotencyKey(String key) {
        return new ToolInvocation(callId, toolName, arguments, context, key);
    }
}
