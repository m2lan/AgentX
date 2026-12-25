package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.policy.ConnectorAccessDecision;
import com.agentx.platform.core.policy.ConnectorAccessRule;
import com.agentx.platform.core.policy.RuleBasedConnectorAccessPolicy;
import com.agentx.platform.core.policy.ToolAccessKind;
import com.agentx.platform.protocol.ConnectorAccessPolicySimulationRequest;
import com.agentx.platform.protocol.ConnectorAccessPolicySimulationView;
import com.agentx.platform.protocol.ConnectorAccessPolicyView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectorAccessPolicyAdminControllerTest {

    private static final String ADMIN_KEY =
        "connector-access-policy-admin-key-0123456789abcdef";

    private static ConnectorAccessPolicyAdminController controller() {
        RuleBasedConnectorAccessPolicy policy = new RuleBasedConnectorAccessPolicy(
            ConnectorAccessDecision.DENY,
            List.of(
                new ConnectorAccessRule(
                    "lookup_customer", ToolAccessKind.READ, ConnectorAccessDecision.ALLOW,
                    Set.of("tenant-a"), Set.of(), Set.of(), Set.of(), Set.of("sales")),
                new ConnectorAccessRule(
                    null, ToolAccessKind.WRITE, ConnectorAccessDecision.DENY,
                    Set.of(), Set.of(), Set.of(), Set.of(), Set.of("contractor"))
            )
        );
        return new ConnectorAccessPolicyAdminController(
            new AdminKeyVerifier(ADMIN_KEY), policy);
    }

    @Test
    void snapshotRequiresAdminKeyAndReturnsTheConfiguredRulesInStableForm() {
        ConnectorAccessPolicyAdminController controller = controller();
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.snapshot(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.snapshot("wrong")).code());

        ConnectorAccessPolicyView view = controller.snapshot(ADMIN_KEY);
        assertEquals("deny", view.defaultEffect());
        assertEquals(2, view.rules().size());
        ConnectorAccessPolicyView.RuleView read = view.rules().get(0);
        assertEquals("lookup_customer", read.tool());
        assertEquals("read", read.access());
        assertEquals("allow", read.effect());
        assertEquals(List.of("tenant-a"), read.tenants());
        assertEquals(List.of("sales"), read.roles());
        ConnectorAccessPolicyView.RuleView write = view.rules().get(1);
        assertEquals(null, write.tool());
        assertEquals("write", write.access());
        assertEquals("deny", write.effect());
        assertEquals(List.of("contractor"), write.roles());
    }

    @Test
    void simulationEvaluatesOnlyTheConfiguredNarrowingPolicyWithAdminKey() {
        ConnectorAccessPolicyAdminController controller = controller();
        ConnectorAccessPolicySimulationRequest readAllowed =
            request("lookup_customer", "read", "tenant-a", List.of("sales"));
        ConnectorAccessPolicySimulationView allowed = controller.simulate(ADMIN_KEY, readAllowed);
        assertTrue(allowed.allowed());

        assertFalse(controller.simulate(ADMIN_KEY,
            request("lookup_customer", "read", "tenant-b", List.of("sales"))).allowed());
        assertFalse(controller.simulate(ADMIN_KEY,
            request("lookup_customer", "read", "tenant-a", List.of("support"))).allowed());
        assertFalse(controller.simulate(ADMIN_KEY,
            request("lookup_customer", "write", "tenant-a", List.of("sales"))).allowed());
        assertFalse(controller.simulate(ADMIN_KEY,
            request("other_tool", "read", "tenant-a", List.of("sales"))).allowed());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.simulate(null, readAllowed)).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> controller.simulate(ADMIN_KEY, null)).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> controller.simulate(ADMIN_KEY,
                    request("lookup_customer", "admin", "tenant-a", List.of("sales")))).code());
    }

    private static ConnectorAccessPolicySimulationRequest request(
        String toolName, String access, String tenantId, List<String> roles
    ) {
        return new ConnectorAccessPolicySimulationRequest(
            toolName,
            access,
            tenantId,
            "workspace-1",
            "agent-1",
            "alice",
            roles
        );
    }
}
