package com.agentx.platform.core.policy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LayeredConnectorAccessPolicyTest {

    @Test
    void staticDenyWinsEvenWhenTheDynamicVersionAllowsEverything() {
        ConnectorAccessPolicy baseline = new RuleBasedConnectorAccessPolicy(
            ConnectorAccessDecision.ALLOW,
            List.of(new ConnectorAccessRule(
                null, null, ConnectorAccessDecision.DENY,
                Set.<String>of(), Set.<String>of(), Set.<String>of(), Set.<String>of(),
                Set.of("contractor"))));
        LayeredConnectorAccessPolicy layered = new LayeredConnectorAccessPolicy(
            baseline,
            (tenant, workspace) -> Optional.of(ConnectorAccessPolicyDefinition.allowAll().toPolicy()));

        assertEquals(ConnectorAccessDecision.DENY, layered.decide(access(Set.of("contractor"))));
        assertEquals(ConnectorAccessDecision.ALLOW, layered.decide(access(Set.of("sales"))));
    }

    @Test
    void dynamicPolicyCanOnlyNarrowAndNoDynamicPolicyLeavesTheBaseline() {
        ConnectorAccessPolicy baseline = ConnectorAccessPolicyDefinition.allowAll().toPolicy();
        LayeredConnectorAccessPolicy noDynamic = new LayeredConnectorAccessPolicy(
            baseline, (tenant, workspace) -> Optional.empty());
        assertEquals(ConnectorAccessDecision.ALLOW, noDynamic.decide(access(Set.of("sales"))));

        ConnectorAccessPolicyDefinition denyRead = new ConnectorAccessPolicyDefinition(
            ConnectorAccessDecision.ALLOW,
            List.of(new ConnectorAccessRule(
                "orders_read", ToolAccessKind.READ, ConnectorAccessDecision.DENY,
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of())));
        LayeredConnectorAccessPolicy narrowed = new LayeredConnectorAccessPolicy(
            baseline, (tenant, workspace) -> Optional.of(denyRead.toPolicy()));
        assertEquals(ConnectorAccessDecision.DENY, narrowed.decide(access(Set.of("sales"))));

        ConnectorAccessPolicy baseDeny = new RuleBasedConnectorAccessPolicy(
            ConnectorAccessDecision.DENY, List.of());
        LayeredConnectorAccessPolicy cannotWiden = new LayeredConnectorAccessPolicy(
            baseDeny, (tenant, workspace) -> Optional.of(ConnectorAccessPolicyDefinition.allowAll().toPolicy()));
        assertEquals(ConnectorAccessDecision.DENY, cannotWiden.decide(access(Set.of("sales"))));
    }

    @Test
    void dynamicPolicyLookupFailureFailsClosed() {
        LayeredConnectorAccessPolicy layered = new LayeredConnectorAccessPolicy(
            ConnectorAccessPolicyDefinition.allowAll().toPolicy(),
            (tenant, workspace) -> {
                throw new IllegalStateException("policy store unavailable");
            });
        assertEquals(ConnectorAccessDecision.DENY, layered.decide(access(Set.of("sales"))));
    }

    private static ConnectorToolAccess access(Set<String> roles) {
        return new ConnectorToolAccess(
            "orders_read", ToolAccessKind.READ, "tenant-a", "workspace-1",
            "agent-1", "alice", roles, "run-1", "sess-1");
    }
}
