package com.agentx.platform.protocol;

/**
 * Acceptance-only seed result for the console approval browser flow. This
 * creates a real RUNNING run and PENDING approval in the deployment's database;
 * it never executes a write tool.
 */
public record SeedApprovalView(String runId, String approvalId, String toolName) {
}
