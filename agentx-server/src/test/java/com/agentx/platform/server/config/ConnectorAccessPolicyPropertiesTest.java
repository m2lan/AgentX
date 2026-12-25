package com.agentx.platform.server.config;

import com.agentx.platform.core.policy.ConnectorAccessDecision;
import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.policy.ConnectorToolAccess;
import com.agentx.platform.core.policy.ToolAccessKind;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConnectorAccessPolicyPropertiesTest {

    @Test
    void bindsRulesAndBuildsANarrowingPolicy() {
        ConnectorAccessPolicyProperties properties = new Binder(
            new MapConfigurationPropertySource(Map.of(
                "agentx.connectors.access-policy.default-effect", "deny",
                "agentx.connectors.access-policy.rules[0].tool", "lookup_customer",
                "agentx.connectors.access-policy.rules[0].access", "read",
                "agentx.connectors.access-policy.rules[0].effect", "allow",
                "agentx.connectors.access-policy.rules[0].tenants", "tenant-a",
                "agentx.connectors.access-policy.rules[0].users", "alice",
                "agentx.connectors.access-policy.rules[0].roles", "analyst,admin"
            )))
            .bind("agentx.connectors.access-policy", ConnectorAccessPolicyProperties.class)
            .get();

        ConnectorAccessPolicy policy = properties.toPolicy();

        assertEquals(ConnectorAccessDecision.ALLOW, policy.decide(access(
            "lookup_customer", ToolAccessKind.READ, "tenant-a", "alice", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.ALLOW, policy.decide(access(
            "lookup_customer", ToolAccessKind.READ, "tenant-a", "alice", Set.of("admin"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(access(
            "lookup_customer", ToolAccessKind.WRITE, "tenant-a", "alice", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(access(
            "lookup_customer", ToolAccessKind.READ, "tenant-a", "bob", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(access(
            "lookup_customer", ToolAccessKind.READ, "tenant-b", "alice", Set.of("analyst"))));
        assertEquals(ConnectorAccessDecision.DENY, policy.decide(access(
            "create_note", ToolAccessKind.READ, "tenant-a", "alice", Set.of("analyst"))));
    }

    @Test
    void emptyConfigurationKeepsTheHistoricalAllowPolicy() {
        ConnectorAccessPolicy policy = new ConnectorAccessPolicyProperties().toPolicy();

        assertEquals(ConnectorAccessDecision.ALLOW, policy.decide(access(
            "anything", ToolAccessKind.WRITE, "tenant-b", "anyone", Set.of())));
    }

    @Test
    void malformedEffectsAccessKindsAndScopesFailClosed() {
        ConnectorAccessPolicyProperties defaultEffect = new ConnectorAccessPolicyProperties();
        defaultEffect.setDefaultEffect("permit");
        assertThrows(IllegalArgumentException.class, defaultEffect::toPolicy);

        ConnectorAccessPolicyProperties badAccess = new ConnectorAccessPolicyProperties();
        ConnectorAccessPolicyProperties.Rule badAccessRule =
            new ConnectorAccessPolicyProperties.Rule();
        badAccessRule.setAccess("execute");
        badAccess.setRules(List.of(badAccessRule));
        assertThrows(IllegalArgumentException.class, badAccess::toPolicy);

        ConnectorAccessPolicyProperties badEffect = new ConnectorAccessPolicyProperties();
        ConnectorAccessPolicyProperties.Rule badEffectRule =
            new ConnectorAccessPolicyProperties.Rule();
        badEffectRule.setEffect("maybe");
        badEffect.setRules(List.of(badEffectRule));
        assertThrows(IllegalArgumentException.class, badEffect::toPolicy);

        ConnectorAccessPolicyProperties badScope = new ConnectorAccessPolicyProperties();
        ConnectorAccessPolicyProperties.Rule badScopeRule =
            new ConnectorAccessPolicyProperties.Rule();
        badScopeRule.setRoles(List.of(" "));
        badScope.setRules(List.of(badScopeRule));
        assertThrows(IllegalArgumentException.class, badScope::toPolicy);
    }

    private static ConnectorToolAccess access(
        String tool,
        ToolAccessKind kind,
        String tenant,
        String user,
        Set<String> roles
    ) {
        return new ConnectorToolAccess(
            tool, kind, tenant, "workspace-1", "agent-1", user, roles,
            "run_1", "sess_1");
    }
}
