package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.RoleCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConnectorRoleCatalogValidatorTest {

    @Test
    void restrictedRoleCatalogAlsoCoversStaticConnectorAllowedRoles() {
        RoleCatalog catalog = new RoleCatalog(List.of("approver"));
        HttpConnectorProperties http = new HttpConnectorProperties();
        HttpConnectorProperties.Tool tool = new HttpConnectorProperties.Tool();
        tool.setAllowedRoles(List.of("approver"));
        http.getTools().add(tool);
        assertDoesNotThrow(() -> new ConnectorRoleCatalogValidator(catalog, http, null));

        tool.setAllowedRoles(List.of("ghost-role"));
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
            () -> new ConnectorRoleCatalogValidator(catalog, http, null));
        assertThrows(IllegalArgumentException.class,
            () -> new ConnectorRoleCatalogValidator(catalog, null, mcpWithRole("ghost-role")));
        assertDoesNotThrow(() -> new ConnectorRoleCatalogValidator(catalog, null, mcpWithRole("approver")));
        assertDoesNotThrow(() -> new ConnectorRoleCatalogValidator(
            new RoleCatalog(List.of()), http, mcpWithRole("anything")));

        ConnectorAccessPolicyProperties policy = new ConnectorAccessPolicyProperties();
        ConnectorAccessPolicyProperties.Rule rule = new ConnectorAccessPolicyProperties.Rule();
        rule.setRoles(List.of("approver"));
        policy.getRules().add(rule);
        assertDoesNotThrow(() -> new ConnectorRoleCatalogValidator(catalog, null, null, policy));
        rule.setRoles(List.of("ghost-role"));
        assertThrows(IllegalArgumentException.class,
            () -> new ConnectorRoleCatalogValidator(catalog, null, null, policy));
    }

    private static McpConnectorProperties mcpWithRole(String role) {
        McpConnectorProperties mcp = new McpConnectorProperties();
        McpConnectorProperties.Server server = new McpConnectorProperties.Server();
        server.setAllowedRoles(List.of(role));
        mcp.getServers().add(server);
        return mcp;
    }
}
