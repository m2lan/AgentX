package com.agentx.platform.core.policy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RuleBasedConnectorAccessPolicyTest {

    @Test
    void denyRulesWinOverAllowRulesAndTheDefaultDecision() {
        ConnectorAccessRule allowAlice = rule(
            "lookup_customer", ToolAccessKind.READ, ConnectorAccessDecision.ALLOW,
            Set.of("tenant-a"), Set.of("workspace-1"), Set.of("agent-1"),
            Set.of("alice"), Set.of("analyst"));
        ConnectorAccessRule denyAlice = rule(
            "lookup_customer", ToolAccessKind.READ, ConnectorAccessDecision.DENY,
            Set.of(), Set.of(), Set.of(), Set.of("alice"), Set.of());
        RuleBasedConnectorAccessPolicy denyFirst = new RuleBasedConnectorAccessPolicy(
            ConnectorAccessDecision.ALLOW, List.of(allowAlice, denyAlice));

        assertEquals(ConnectorAccessDecision.DENY, denyFirst.decide(
            access("lookup_customer", ToolAccessKind.READ, "alice", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.ALLOW, denyFirst.decide(
            access("lookup_customer", ToolAccessKind.READ, "bob", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.ALLOW, denyFirst.decide(
            access("create_note", ToolAccessKind.READ, "alice", Set.of())));

        RuleBasedConnectorAccessPolicy defaultDeny = new RuleBasedConnectorAccessPolicy(
            ConnectorAccessDecision.DENY, List.of(allowAlice));
        assertEquals(ConnectorAccessDecision.ALLOW, defaultDeny.decide(
            access("lookup_customer", ToolAccessKind.READ, "alice", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.DENY, defaultDeny.decide(
            access("lookup_customer", ToolAccessKind.READ, "alice", Set.of())));
        assertEquals(ConnectorAccessDecision.DENY, defaultDeny.decide(
            access("create_note", ToolAccessKind.READ, "alice", Set.of("analyst"))));
    }

    @Test
    void aRuleMustMatchEveryConfiguredDimensionAndEmptyDimensionsMeanAny() {
        ConnectorAccessRule specific = rule(
            "lookup_customer", ToolAccessKind.READ, ConnectorAccessDecision.ALLOW,
            Set.of("tenant-a"), Set.of("workspace-1"), Set.of("agent-1"),
            Set.of("alice"), Set.of("analyst"));
        RuleBasedConnectorAccessPolicy policy = new RuleBasedConnectorAccessPolicy(
            ConnectorAccessDecision.DENY, List.of(specific));
        ConnectorToolAccess matching = access(
            "lookup_customer", ToolAccessKind.READ, "alice", Set.of("analyst"));

        assertEquals(ConnectorAccessDecision.ALLOW, policy.decide(matching));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(
            access("lookup_customer", ToolAccessKind.WRITE, "alice", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(
            access("create_note", ToolAccessKind.READ, "alice", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(
            access("lookup_customer", ToolAccessKind.READ, "bob", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(
            access("lookup_customer", ToolAccessKind.READ, "alice", Set.of("support"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(
            new ConnectorToolAccess(
                "lookup_customer", ToolAccessKind.READ, "tenant-b", "workspace-1",
                "agent-1", "alice", Set.of("analyst"), "run_1", "sess_1")));

        ConnectorAccessRule anyToolAndAnyAccess = rule(
            null, null, ConnectorAccessDecision.ALLOW,
            Set.of(), Set.of(), Set.of(), Set.of(), Set.of());
        RuleBasedConnectorAccessPolicy allowAllByRule = new RuleBasedConnectorAccessPolicy(
            ConnectorAccessDecision.DENY, List.of(anyToolAndAnyAccess));
        assertEquals(ConnectorAccessDecision.ALLOW, allowAllByRule.decide(
            access("create_note", ToolAccessKind.WRITE, "bob", Set.of())));
    }

    @Test
    void malformedRulesAndPoliciesFailClosedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new ConnectorAccessRule(
            " ", ToolAccessKind.READ, ConnectorAccessDecision.DENY,
            Set.of(), Set.of(), Set.of(), Set.of(), Set.of()));
        assertThrows(NullPointerException.class, () -> new ConnectorAccessRule(
            "lookup_customer", ToolAccessKind.READ, null,
            Set.of(), Set.of(), Set.of(), Set.of(), Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new ConnectorAccessRule(
            "lookup_customer", ToolAccessKind.READ, ConnectorAccessDecision.DENY,
            Set.of(), Set.of(), Set.of(), Set.of(), Set.of(" ")));
        assertThrows(NullPointerException.class,
            () -> new RuleBasedConnectorAccessPolicy(null, List.of()));
        assertThrows(IllegalArgumentException.class,
            () -> new RuleBasedConnectorAccessPolicy(
                ConnectorAccessDecision.ALLOW, java.util.Arrays.asList((ConnectorAccessRule) null)));
        assertEquals(ConnectorAccessDecision.ALLOW,
            ConnectorAccessPolicy.allowAll().decide(
                access("anything", ToolAccessKind.WRITE, "alice", Set.of())));
    }

    private static ConnectorToolAccess access(
        String tool,
        ToolAccessKind accessKind,
        String user,
        Set<String> roles
    ) {
        return new ConnectorToolAccess(
            tool, accessKind, "tenant-a", "workspace-1", "agent-1",
            user, roles, "run_1", "sess_1");
    }

    private static ConnectorAccessRule rule(
        String tool,
        ToolAccessKind access,
        ConnectorAccessDecision effect,
        Set<String> tenants,
        Set<String> workspaces,
        Set<String> agents,
        Set<String> users,
        Set<String> roles
    ) {
        return new ConnectorAccessRule(
            tool, access, effect, tenants, workspaces, agents, users, roles);
    }
}
