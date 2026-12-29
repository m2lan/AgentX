package com.agentx.platform.core.execution;

/**
 * Lifecycle of one approved write-tool execution.
 *
 * <pre>
 * PENDING_EXECUTION -> EXECUTING -> SUCCEEDED
 *                                -> FAILED
 *                                -> UNKNOWN_OUTCOME -> RESOLVED_SUCCEEDED
 *                                                    -> RESOLVED_FAILED
 * </pre>
 *
 * <p>{@code UNKNOWN_OUTCOME} is terminal for automated execution: it can only
 * move to a human reconciliation result, never back to EXECUTING. That rule is
 * the basis for prohibiting blind retries.</p>
 */
public enum WriteExecutionStatus {
    PENDING_EXECUTION,
    EXECUTING,
    SUCCEEDED,
    FAILED,
    UNKNOWN_OUTCOME,
    RESOLVED_SUCCEEDED,
    RESOLVED_FAILED;

    public boolean canTransitionTo(WriteExecutionStatus target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case PENDING_EXECUTION -> target == EXECUTING;
            case EXECUTING -> target == SUCCEEDED
                || target == FAILED
                || target == UNKNOWN_OUTCOME;
            case UNKNOWN_OUTCOME -> target == RESOLVED_SUCCEEDED
                || target == RESOLVED_FAILED;
            case SUCCEEDED, FAILED, RESOLVED_SUCCEEDED, RESOLVED_FAILED -> false;
        };
    }

    public boolean finished() {
        return this == SUCCEEDED || this == FAILED || this == UNKNOWN_OUTCOME
            || this == RESOLVED_SUCCEEDED || this == RESOLVED_FAILED;
    }

    public boolean resolved() {
        return this == RESOLVED_SUCCEEDED || this == RESOLVED_FAILED;
    }

    public boolean awaitingExecution() {
        return this == PENDING_EXECUTION;
    }
}
