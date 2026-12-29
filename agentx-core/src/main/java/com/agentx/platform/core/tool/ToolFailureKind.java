package com.agentx.platform.core.tool;

/**
 * Fixed, safe classification of a failed tool call.
 *
 * <p>A definitive failure means the implementation can prove that no
 * side-effecting call was accepted by the upstream system (for example a
 * request-validation failure). An uncertain failure means the call may have
 * changed external state: network timeouts, lost connections, interrupted
 * requests or an unreadable receipt. Write-tool callers must persist uncertain
 * failures as {@code UNKNOWN_OUTCOME} and never retry automatically.</p>
 */
public enum ToolFailureKind {
    NONE(false),
    DEFINITIVE(false),
    TIMEOUT(true),
    CONNECTION_ERROR(true),
    INTERRUPTED(true),
    INVALID_RESPONSE(true),
    EXECUTION_ERROR(true);

    private final boolean uncertain;

    ToolFailureKind(boolean uncertain) {
        this.uncertain = uncertain;
    }

    public boolean uncertain() {
        return uncertain;
    }
}
