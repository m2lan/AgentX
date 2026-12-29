package com.agentx.platform.core.model;

/**
 * Non-sensitive model selector metadata exposed to the console. Provider
 * endpoints, API keys and headers are intentionally absent.
 */
public record ModelOption(
    String ref,
    String displayName,
    String description
) {
}
