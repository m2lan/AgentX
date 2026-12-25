package com.agentx.platform.protocol;

import java.util.List;

/**
 * Admin-only policy simulation input. These values are not used for a real
 * authorization decision; they let an operator ask which effect the configured
 * narrowing policy alone would return for a hypothetical connector call.
 */
public record ConnectorAccessPolicySimulationRequest(
    String toolName,
    String access,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    List<String> roles
) {
}
