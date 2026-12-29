package com.agentx.platform.core.tool;

import java.util.Objects;

/**
 * Result returned to the model. Failure content is model-visible, so tool
 * authors must not put credentials, stack traces or internal URLs in it.
 *
 * <p>The failure kind is never sent to the model. It lets the runtime record
 * whether a side effect is known to have failed definitively or may have
 * happened without a readable receipt. Legacy two-argument results default to
 * a definitive failure.</p>
 */
public record ToolResult(boolean success, String content, ToolFailureKind failureKind) {

    public static final int MAX_CONTENT_LENGTH = 200_000;

    public ToolResult {
        content = content == null ? "" : content;
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(
                "Tool result is too large (maximum " + MAX_CONTENT_LENGTH + " characters)");
        }
        failureKind = failureKind == null
            ? (success ? ToolFailureKind.NONE : ToolFailureKind.DEFINITIVE)
            : failureKind;
        if (success && failureKind != ToolFailureKind.NONE) {
            throw new IllegalArgumentException("A successful tool result cannot carry a failure kind");
        }
        if (!success && failureKind == ToolFailureKind.NONE) {
            throw new IllegalArgumentException("A failed tool result must carry a failure kind");
        }
    }

    public ToolResult(boolean success, String content) {
        this(success, content, success ? ToolFailureKind.NONE : ToolFailureKind.DEFINITIVE);
    }

    public static ToolResult success(String content) {
        return new ToolResult(true, content, ToolFailureKind.NONE);
    }

    /**
     * A proven failure where no upstream side effect was accepted.
     */
    public static ToolResult failure(String safeMessage) {
        return new ToolResult(false, safeMessage, ToolFailureKind.DEFINITIVE);
    }

    /**
     * A failure where the upstream may have accepted the call even though no
     * readable receipt was returned. The fixed kind must be one of the
     * uncertain classifications.
     */
    public static ToolResult unknownOutcome(ToolFailureKind kind, String safeMessage) {
        Objects.requireNonNull(kind, "kind");
        if (!kind.uncertain() || kind == ToolFailureKind.NONE) {
            throw new IllegalArgumentException("kind must be an uncertain failure classification");
        }
        return new ToolResult(false, safeMessage, kind);
    }

    public boolean uncertain() {
        return !success && failureKind.uncertain();
    }
}
