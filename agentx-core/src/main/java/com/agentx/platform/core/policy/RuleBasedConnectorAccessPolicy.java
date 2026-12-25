package com.agentx.platform.core.policy;

import java.util.List;
import java.util.Objects;

/**
 * Evaluates explicit rules with deny precedence. Every matching DENY rule
 * wins; otherwise a matching ALLOW rule turns a default-deny policy into an
 * allow for that request, or keeps a default-allow policy allowed. Rules are
 * only narrowing because the caller has already applied connector-level
 * allowlists and scope filters.
 */
public final class RuleBasedConnectorAccessPolicy implements ConnectorAccessPolicy {

    private final ConnectorAccessDecision defaultDecision;
    private final List<ConnectorAccessRule> rules;

    public RuleBasedConnectorAccessPolicy(
        ConnectorAccessDecision defaultDecision,
        List<ConnectorAccessRule> rules
    ) {
        this.defaultDecision = Objects.requireNonNull(defaultDecision, "defaultDecision");
        Objects.requireNonNull(rules, "rules");
        if (rules.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Access policy rules must not contain null");
        }
        this.rules = List.copyOf(rules);
    }

    public ConnectorAccessDecision defaultDecision() {
        return defaultDecision;
    }

    public List<ConnectorAccessRule> rules() {
        return rules;
    }

    @Override
    public ConnectorAccessDecision decide(ConnectorToolAccess access) {
        Objects.requireNonNull(access, "access");
        boolean allowed = defaultDecision == ConnectorAccessDecision.ALLOW;
        for (ConnectorAccessRule rule : rules) {
            if (!rule.matches(access)) {
                continue;
            }
            if (rule.effect() == ConnectorAccessDecision.DENY) {
                return ConnectorAccessDecision.DENY;
            }
            allowed = true;
        }
        return allowed ? ConnectorAccessDecision.ALLOW : ConnectorAccessDecision.DENY;
    }
}
