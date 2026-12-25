package com.agentx.platform.connector.mcp;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One tool discovered from an MCP server's {@code tools/list} response. The
 * input schema is passed through unchanged as model-facing JSON Schema; the
 * connector never derives read-only classification from the server's
 * annotations.
 */
public record McpToolInfo(
    String name,
    String description,
    Map<String, Object> inputSchema
) {

    public McpToolInfo {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("MCP tool name must not be blank");
        }
        inputSchema = inputSchema == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(inputSchema));
    }
}
