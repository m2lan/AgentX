package com.agentx.platform.core.policy;

import java.util.Objects;
import java.util.Optional;

/**
 * Applies the static startup policy and the currently published dynamic policy.
 * Both layers must allow; either layer can only narrow. A dynamic-policy lookup
 * failure fails closed.
 */
public final class LayeredConnectorAccessPolicy implements ConnectorAccessPolicy {

    private final ConnectorAccessPolicy baseline;
    private final ConnectorAccessPolicyProvider dynamicPolicies;

    public LayeredConnectorAccessPolicy(
        ConnectorAccessPolicy baseline,
        ConnectorAccessPolicyProvider dynamicPolicies
    ) {
        this.baseline = Objects.requireNonNull(baseline, "baseline");
        this.dynamicPolicies = Objects.requireNonNull(dynamicPolicies, "dynamicPolicies");
    }

    public ConnectorAccessPolicy baseline() {
        return baseline;
    }

    @Override
    public ConnectorAccessDecision decide(ConnectorToolAccess access) {
        Objects.requireNonNull(access, "access");
        if (baseline.decide(access) == ConnectorAccessDecision.DENY) {
            return ConnectorAccessDecision.DENY;
        }
        try {
            Optional<ConnectorAccessPolicy> dynamic = dynamicPolicies.activePolicy(
                access.tenantId(), access.workspaceId());
            if (dynamic.isPresent()
                && dynamic.get().decide(access) == ConnectorAccessDecision.DENY) {
                return ConnectorAccessDecision.DENY;
            }
            return ConnectorAccessDecision.ALLOW;
        } catch (RuntimeException unavailable) {
            return ConnectorAccessDecision.DENY;
        }
    }
}
