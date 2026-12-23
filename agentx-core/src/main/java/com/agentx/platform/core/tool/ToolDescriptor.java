package com.agentx.platform.core.tool;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Collections;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Platform-owned description of a callable read-only capability.
 *
 * <p>{@code name} is the stable capability identifier shown to the model. It
 * intentionally contains only provider-safe characters so it can be used by
 * different runtimes without a lossy name conversion.</p>
 */
public record ToolDescriptor(
    String name,
    String description,
    Map<String, Object> inputSchema
) {

    private static final Pattern NAME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_-]{0,63}$");

    public ToolDescriptor {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                "Tool name must start with a letter and contain at most 64 letters, digits, '_' or '-'");
        }
        if (description == null || description.isBlank() || description.length() > 2_000) {
            throw new IllegalArgumentException("Tool description must be non-blank and at most 2000 characters");
        }
        Objects.requireNonNull(inputSchema, "inputSchema");
        if (!"object".equals(inputSchema.get("type"))) {
            throw new IllegalArgumentException("Tool inputSchema must describe a JSON object");
        }
        inputSchema = Collections.unmodifiableMap(new LinkedHashMap<>(inputSchema));
    }
}
