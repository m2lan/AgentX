package com.agentx.platform.protocol;

/**
 * Human reconciliation conclusion for an UNKNOWN_OUTCOME write execution.
 * {@code outcome} is {@code succeeded} or {@code failed}; {@code note} is
 * required and bounded. Neither value ever causes a write tool to be called.
 */
public record ResolveWriteExecutionRequest(String outcome, String note) {
}
