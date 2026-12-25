package com.agentx.platform.protocol;

import java.util.List;

/**
 * Admin-only, read-only snapshot of the startup-configured connector access
 * policy. Empty scope lists mean "any" on that dimension.
 */
public record ConnectorAccessPolicyView(
    String defaultEffect,
    List<RuleView> rules
) {

    public record RuleView(
        String tool,
        String access,
        String effect,
        List<String> tenants,
        List<String> workspaces,
        List<String> agents,
        List<String> users,
        List<String> roles
    ) {
    }
}
