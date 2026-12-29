package com.agentx.platform.core.policy;

import java.util.Optional;

/**
 * Resolves the currently published dynamic policy for a workspace.
 */
@FunctionalInterface
public interface ConnectorAccessPolicyProvider {

    Optional<ConnectorAccessPolicy> activePolicy(String tenantId, String workspaceId);
}
