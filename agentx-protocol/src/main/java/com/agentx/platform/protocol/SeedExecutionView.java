package com.agentx.platform.protocol;

public record SeedExecutionView(
    String executionId,
    String toolName,
    String status,
    String failureClass
) {
}
