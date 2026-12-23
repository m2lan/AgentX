package com.agentx.platform.core.tool;

/**
 * Result returned to the model. Failure content is model-visible, so tool
 * authors must not put credentials, stack traces or internal URLs in it.
 */
public record ToolResult(boolean success, String content) {

    public static final int MAX_CONTENT_LENGTH = 200_000;

    public ToolResult {
        content = content == null ? "" : content;
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(
                "Tool result is too large (maximum " + MAX_CONTENT_LENGTH + " characters)");
        }
    }

    public static ToolResult success(String content) {
        return new ToolResult(true, content);
    }

    public static ToolResult failure(String safeMessage) {
        return new ToolResult(false, safeMessage);
    }
}
