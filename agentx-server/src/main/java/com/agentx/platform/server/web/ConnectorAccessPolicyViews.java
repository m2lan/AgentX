package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.policy.ConnectorAccessDecision;
import com.agentx.platform.core.policy.ConnectorAccessPolicyDefinition;
import com.agentx.platform.core.policy.ConnectorAccessPolicyState;
import com.agentx.platform.core.policy.ConnectorAccessPolicyVersion;
import com.agentx.platform.core.policy.ConnectorAccessRule;
import com.agentx.platform.core.policy.ToolAccessKind;
import com.agentx.platform.protocol.ConnectorAccessPolicyStateView;
import com.agentx.platform.protocol.ConnectorAccessPolicyVersionView;
import com.agentx.platform.protocol.ConnectorAccessPolicyView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Converts between protocol policy views and the core immutable definition.
 */
final class ConnectorAccessPolicyViews {

    private ConnectorAccessPolicyViews() {
    }

    static ConnectorAccessPolicyDefinition definition(ConnectorAccessPolicyView view) {
        if (view == null) {
            throw PlatformException.invalid("policy definition is required");
        }
        ConnectorAccessDecision fallback;
        if (view.defaultEffect() == null) {
            throw PlatformException.invalid("defaultEffect must be allow or deny");
        }
        fallback = switch (view.defaultEffect().trim().toLowerCase(Locale.ROOT)) {
            case "allow" -> ConnectorAccessDecision.ALLOW;
            case "deny" -> ConnectorAccessDecision.DENY;
            default -> throw PlatformException.invalid("defaultEffect must be allow or deny");
        };
        List<ConnectorAccessRule> rules = new ArrayList<>();
        if (view.rules() != null) {
            for (ConnectorAccessPolicyView.RuleView raw : view.rules()) {
                if (raw == null) {
                    throw PlatformException.invalid("rules must not contain null");
                }
                try {
                    rules.add(new ConnectorAccessRule(
                        trimToNull(raw.tool()),
                        access(raw.access()),
                        effect(raw.effect()),
                        values(raw.tenants()),
                        values(raw.workspaces()),
                        values(raw.agents()),
                        values(raw.users()),
                        values(raw.roles())));
                } catch (IllegalArgumentException invalid) {
                    throw PlatformException.invalid(
                        "Invalid connector access policy rule: " + invalid.getMessage());
                }
            }
        }
        return new ConnectorAccessPolicyDefinition(fallback, rules);
    }

    static ConnectorAccessPolicyView view(ConnectorAccessPolicyDefinition definition) {
        List<ConnectorAccessPolicyView.RuleView> rules = definition.rules().stream()
            .map(rule -> new ConnectorAccessPolicyView.RuleView(
                rule.toolName(),
                rule.access() == null ? "any" : rule.access().name().toLowerCase(Locale.ROOT),
                rule.effect().name().toLowerCase(Locale.ROOT),
                sorted(rule.tenants()),
                sorted(rule.workspaces()),
                sorted(rule.agents()),
                sorted(rule.users()),
                sorted(rule.roles())))
            .toList();
        return new ConnectorAccessPolicyView(
            definition.defaultDecision().name().toLowerCase(Locale.ROOT), rules);
    }

    static ConnectorAccessPolicyStateView state(ConnectorAccessPolicyState state) {
        return new ConnectorAccessPolicyStateView(
            state.tenantId(), state.workspaceId(), view(state.draft()),
            state.revision(), state.latestVersion(), state.publishedVersion(),
            state.hasUnpublishedChanges(), state.updatedAt(), state.updatedBy());
    }

    static ConnectorAccessPolicyVersionView version(ConnectorAccessPolicyVersion version) {
        return new ConnectorAccessPolicyVersionView(
            version.version(), version.sourceRevision(), view(version.definition()),
            version.publishedAt(), version.publishedBy());
    }

    static ToolAccessKind access(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("access must be any, read or write");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "any" -> null;
            case "read" -> ToolAccessKind.READ;
            case "write" -> ToolAccessKind.WRITE;
            default -> throw new IllegalArgumentException("access must be any, read or write");
        };
    }

    static ConnectorAccessDecision effect(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("effect must be allow or deny");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "allow" -> ConnectorAccessDecision.ALLOW;
            case "deny" -> ConnectorAccessDecision.DENY;
            default -> throw new IllegalArgumentException("effect must be allow or deny");
        };
    }

    private static Set<String> values(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(raw);
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        return value.isEmpty() ? null : value;
    }

    private static List<String> sorted(Set<String> values) {
        return values.stream().sorted().toList();
    }
}
