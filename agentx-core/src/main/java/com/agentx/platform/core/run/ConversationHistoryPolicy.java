package com.agentx.platform.core.run;

/**
 * Bounds for previous successful exchanges sent to a new run.
 *
 * <p>Only contiguous prior successful exchanges are kept. An exchange's cost
 * is its user input plus assistant reply character count. If a newer exchange
 * exceeds the remaining budget, it and older exchanges are omitted rather
 * than creating a history with temporal gaps.</p>
 */
public record ConversationHistoryPolicy(int maxRuns, int maxChars) {

    public static final int DEFAULT_MAX_RUNS = 10;
    public static final int DEFAULT_MAX_CHARS = 32_000;

    public ConversationHistoryPolicy {
        if (maxRuns < 0 || maxRuns > 1_000) {
            throw new IllegalArgumentException("maxRuns must be between 0 and 1000");
        }
        if (maxChars < 0 || maxChars > 1_000_000) {
            throw new IllegalArgumentException("maxChars must be between 0 and 1000000");
        }
    }

    public static ConversationHistoryPolicy defaults() {
        return new ConversationHistoryPolicy(DEFAULT_MAX_RUNS, DEFAULT_MAX_CHARS);
    }
}
