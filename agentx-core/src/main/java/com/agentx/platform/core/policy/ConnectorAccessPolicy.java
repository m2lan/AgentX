package com.agentx.platform.core.policy;

/**
 * Host-supplied narrowing policy for tools exposed to a run.
 *
 * <p>Policies are evaluated after the connector's own allowlist/scope gate has
 * selected its tools (listing) and again immediately before a tool is
 * invoked. They can only narrow access; returning {@code ALLOW} never makes a
 * tool visible that a provider or connector configuration did not already
 * authorize. Denials return a fixed model-visible failure, never the policy's
 * internal reason or matched rule.</p>
 */
@FunctionalInterface
public interface ConnectorAccessPolicy {

    String DENIED_MESSAGE = "Tool access denied by policy";

    ConnectorAccessDecision decide(ConnectorToolAccess access);

    static ConnectorAccessPolicy allowAll() {
        return access -> ConnectorAccessDecision.ALLOW;
    }
}
