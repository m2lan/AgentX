package com.agentx.platform.core.runtime;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Token usage reported by a model provider for one model call. {@code timeSeconds}
 * is the provider-reported elapsed time when available. Counts are non-negative;
 * {@code cachedTokens} and {@code reasoningTokens} are subsets reported by the
 * provider, while {@code totalTokens} is the provider's total for budgeting.
 */
public record ModelUsage(
    String modelCallId,
    String modelName,
    long inputTokens,
    long outputTokens,
    long cachedTokens,
    long cacheCreationTokens,
    long reasoningTokens,
    long toolUsePromptTokens,
    long totalTokens,
    double timeSeconds
) implements RuntimeOutput {

    public ModelUsage {
        if (inputTokens < 0 || outputTokens < 0 || cachedTokens < 0
            || cacheCreationTokens < 0 || reasoningTokens < 0
            || toolUsePromptTokens < 0 || totalTokens < 0
            || !Double.isFinite(timeSeconds) || timeSeconds < 0) {
            throw new IllegalArgumentException("Model usage values must be finite and non-negative");
        }
    }

    /**
     * Public event payload. Contains only accounting metadata and the provider
     * model name, never prompts, completions or provider response objects.
     */
    public Map<String, Object> toEventData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("modelCallId", modelCallId);
        data.put("modelName", modelName);
        data.put("inputTokens", inputTokens);
        data.put("outputTokens", outputTokens);
        data.put("cachedTokens", cachedTokens);
        data.put("cacheCreationTokens", cacheCreationTokens);
        data.put("reasoningTokens", reasoningTokens);
        data.put("toolUsePromptTokens", toolUsePromptTokens);
        data.put("totalTokens", totalTokens);
        data.put("timeSeconds", timeSeconds);
        return Collections.unmodifiableMap(data);
    }
}
