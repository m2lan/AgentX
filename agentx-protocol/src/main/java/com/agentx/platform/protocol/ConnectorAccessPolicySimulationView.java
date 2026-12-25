package com.agentx.platform.protocol;

/**
 * Effect of the configured narrowing policy for a hypothetical call. This
 * says nothing about connector allowlists, token scope, approval or upstream
 * resource authorization.
 */
public record ConnectorAccessPolicySimulationView(
    boolean allowed
) {
}
