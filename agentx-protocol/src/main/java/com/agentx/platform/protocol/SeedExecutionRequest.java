package com.agentx.platform.protocol;

/**
 * Acceptance-only request to seed one UNKNOWN_OUTCOME execution row.
 */
public record SeedExecutionRequest(String agentId) {
}
