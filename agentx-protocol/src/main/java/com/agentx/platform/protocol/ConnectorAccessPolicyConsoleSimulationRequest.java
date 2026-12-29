package com.agentx.platform.protocol;

import java.util.List;

/**
 * Read-only simulation against either an explicit candidate draft or a stored
 * immutable version. Tenant/workspace always come from the console session.
 */
public record ConnectorAccessPolicyConsoleSimulationRequest(
    ConnectorAccessPolicyView candidate,
    Long version,
    String toolName,
    String access,
    String agentId,
    String externalUserId,
    List<String> roles
) {
}
