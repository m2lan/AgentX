package com.agentx.platform.server.config;

import com.agentx.platform.core.policy.ConnectorAccessDecision;
import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.policy.ConnectorAccessRule;
import com.agentx.platform.core.policy.RuleBasedConnectorAccessPolicy;
import com.agentx.platform.core.policy.ToolAccessKind;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Administrator-configured narrowing rules applied after a connector's own
 * allowlists and scopes. Empty configuration keeps the historical allow-all
 * policy (which still means "allow only what the connector already
 * authorized").
 */
@ConfigurationProperties(prefix = "agentx.connectors.access-policy")
public class ConnectorAccessPolicyProperties {

    private String defaultEffect = "allow";
    private List<Rule> rules = new ArrayList<>();

    public String getDefaultEffect() {
        return defaultEffect;
    }

    public void setDefaultEffect(String defaultEffect) {
        this.defaultEffect = defaultEffect;
    }

    public List<Rule> getRules() {
        return rules;
    }

    public void setRules(List<Rule> rules) {
        this.rules = rules == null ? new ArrayList<>() : rules;
    }

    /**
     * Builds the immutable policy. Invalid effects, access kinds, blank scope
     * entries or null rules fail startup instead of silently widening access.
     */
    public ConnectorAccessPolicy toPolicy() {
        ConnectorAccessDecision fallback = decision(
            defaultEffect, "agentx.connectors.access-policy.default-effect");
        List<ConnectorAccessRule> parsed = new ArrayList<>(rules.size());
        for (int index = 0; index < rules.size(); index++) {
            Rule rule = rules.get(index);
            String field = "agentx.connectors.access-policy.rules[" + index + "]";
            if (rule == null) {
                throw new IllegalArgumentException(field + " must not be null");
            }
            String tool = rule.getTool();
            if (tool != null) {
                tool = tool.trim();
                if (tool.isEmpty()) {
                    tool = null;
                }
            }
            parsed.add(new ConnectorAccessRule(
                tool,
                access(rule.getAccess(), field + ".access"),
                decision(rule.getEffect(), field + ".effect"),
                values(rule.getTenants(), field + ".tenants"),
                values(rule.getWorkspaces(), field + ".workspaces"),
                values(rule.getAgents(), field + ".agents"),
                values(rule.getUsers(), field + ".users"),
                values(rule.getRoles(), field + ".roles")
            ));
        }
        return new RuleBasedConnectorAccessPolicy(fallback, parsed);
    }

    private static ConnectorAccessDecision decision(String raw, String field) {
        if (raw == null) {
            throw new IllegalArgumentException(field + " must be allow or deny");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "allow" -> ConnectorAccessDecision.ALLOW;
            case "deny" -> ConnectorAccessDecision.DENY;
            default -> throw new IllegalArgumentException(field + " must be allow or deny");
        };
    }

    private static ToolAccessKind access(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "any" -> null;
            case "read" -> ToolAccessKind.READ;
            case "write" -> ToolAccessKind.WRITE;
            default -> throw new IllegalArgumentException(
                field + " must be any, read or write");
        };
    }

    private static Set<String> values(List<String> raw, String field) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String value : raw) {
            if (value == null || value.isBlank() || value.length() > 128) {
                throw new IllegalArgumentException(
                    field + " entries must be 1-128 non-blank characters");
            }
            values.add(value);
        }
        return Set.copyOf(values);
    }

    public static class Rule {

        private String tool;
        private String access = "any";
        private String effect = "deny";
        private List<String> tenants = new ArrayList<>();
        private List<String> workspaces = new ArrayList<>();
        private List<String> agents = new ArrayList<>();
        private List<String> users = new ArrayList<>();
        private List<String> roles = new ArrayList<>();

        public String getTool() {
            return tool;
        }

        public void setTool(String tool) {
            this.tool = tool;
        }

        public String getAccess() {
            return access;
        }

        public void setAccess(String access) {
            this.access = access;
        }

        public String getEffect() {
            return effect;
        }

        public void setEffect(String effect) {
            this.effect = effect;
        }

        public List<String> getTenants() {
            return tenants;
        }

        public void setTenants(List<String> tenants) {
            this.tenants = tenants == null ? new ArrayList<>() : tenants;
        }

        public List<String> getWorkspaces() {
            return workspaces;
        }

        public void setWorkspaces(List<String> workspaces) {
            this.workspaces = workspaces == null ? new ArrayList<>() : workspaces;
        }

        public List<String> getAgents() {
            return agents;
        }

        public void setAgents(List<String> agents) {
            this.agents = agents == null ? new ArrayList<>() : agents;
        }

        public List<String> getUsers() {
            return users;
        }

        public void setUsers(List<String> users) {
            this.users = users == null ? new ArrayList<>() : users;
        }

        public List<String> getRoles() {
            return roles;
        }

        public void setRoles(List<String> roles) {
            this.roles = roles == null ? new ArrayList<>() : roles;
        }
    }
}
