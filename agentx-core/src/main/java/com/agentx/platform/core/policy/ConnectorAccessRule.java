package com.agentx.platform.core.policy;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * One narrowing rule. A null tool name or null access kind means "any"; an
 * empty scope or role set also means "any" on that dimension. Dimensions are
 * ANDed and values inside a set are ORed.
 */
public record ConnectorAccessRule(
    String toolName,
    ToolAccessKind access,
    ConnectorAccessDecision effect,
    Set<String> tenants,
    Set<String> workspaces,
    Set<String> agents,
    Set<String> users,
    Set<String> roles
) {

    public ConnectorAccessRule {
        Objects.requireNonNull(effect, "effect");
        if (toolName != null && toolName.isBlank()) {
            throw new IllegalArgumentException("Rule tool name must be null or non-blank");
        }
        tenants = scopeSet("tenants", tenants);
        workspaces = scopeSet("workspaces", workspaces);
        agents = scopeSet("agents", agents);
        users = scopeSet("users", users);
        roles = scopeSet("roles", roles);
    }

    public boolean matches(ConnectorToolAccess candidate) {
        if (toolName != null && !toolName.equals(candidate.toolName())) {
            return false;
        }
        if (access != null && access != candidate.access()) {
            return false;
        }
        if (!matchesAny(tenants, candidate.tenantId())
            || !matchesAny(workspaces, candidate.workspaceId())
            || !matchesAny(agents, candidate.agentId())
            || !matchesAny(users, candidate.externalUserId())) {
            return false;
        }
        return roles.isEmpty() || !Collections.disjoint(roles, candidate.roles());
    }

    private static boolean matchesAny(Set<String> allowed, String value) {
        return allowed.isEmpty() || allowed.contains(value);
    }

    private static Set<String> scopeSet(String name, Set<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> copy = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank() || value.length() > 128) {
                throw new IllegalArgumentException(
                    "Rule " + name + " must contain 1-128 non-blank characters");
            }
            copy.add(value);
        }
        return Collections.unmodifiableSet(copy);
    }
}
