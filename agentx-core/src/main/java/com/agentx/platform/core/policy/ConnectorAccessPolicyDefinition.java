package com.agentx.platform.core.policy;

import java.util.List;
import java.util.Objects;

/**
 * Immutable content of one access-policy draft/version snapshot.
 */
public record ConnectorAccessPolicyDefinition(
    ConnectorAccessDecision defaultDecision,
    List<ConnectorAccessRule> rules
) {

    public ConnectorAccessPolicyDefinition {
        Objects.requireNonNull(defaultDecision, "defaultDecision");
        rules = rules == null ? List.of() : List.copyOf(rules);
        if (rules.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Policy rules must not contain null");
        }
    }

    public static ConnectorAccessPolicyDefinition allowAll() {
        return new ConnectorAccessPolicyDefinition(ConnectorAccessDecision.ALLOW, List.of());
    }

    public ConnectorAccessPolicy toPolicy() {
        return new RuleBasedConnectorAccessPolicy(defaultDecision, rules);
    }
}
