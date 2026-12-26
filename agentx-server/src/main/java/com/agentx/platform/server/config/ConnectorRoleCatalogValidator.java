package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.error.PlatformException;

import java.util.List;
import java.util.Objects;

/**
 * When an admin-configured embed-token role catalog exists, every static
 * connector allowed-roles gate must use names from that same catalog. An
 * empty catalog keeps the legacy unrestricted behavior.
 */
public final class ConnectorRoleCatalogValidator {

    public ConnectorRoleCatalogValidator(
        RoleCatalog catalog,
        HttpConnectorProperties http,
        McpConnectorProperties mcp
    ) {
        this(catalog, http, mcp, null);
    }

    public ConnectorRoleCatalogValidator(
        RoleCatalog catalog,
        HttpConnectorProperties http,
        McpConnectorProperties mcp,
        ConnectorAccessPolicyProperties accessPolicy
    ) {
        Objects.requireNonNull(catalog, "catalog");
        if (!catalog.isRestricted()) {
            return;
        }
        if (http != null) {
            validateHttp(catalog, http);
        }
        if (mcp != null) {
            validateMcp(catalog, mcp);
        }
        if (accessPolicy != null) {
            validateAccessPolicy(catalog, accessPolicy);
        }
    }

    private static void validateHttp(RoleCatalog catalog, HttpConnectorProperties http) {
        if (http.getTools() != null) {
            for (int index = 0; index < http.getTools().size(); index++) {
                validate(catalog, "agentx.connectors.http.tools[" + index + "]",
                    http.getTools().get(index).getAllowedRoles());
            }
        }
        if (http.getWriteTools() != null) {
            for (int index = 0; index < http.getWriteTools().size(); index++) {
                validate(catalog, "agentx.connectors.http.write-tools[" + index + "]",
                    http.getWriteTools().get(index).getAllowedRoles());
            }
        }
        if (http.getOpenapi() != null) {
            for (int index = 0; index < http.getOpenapi().size(); index++) {
                validate(catalog, "agentx.connectors.http.openapi[" + index + "]",
                    http.getOpenapi().get(index).getAllowedRoles());
            }
        }
        if (http.getOpenapiWrite() != null) {
            for (int index = 0; index < http.getOpenapiWrite().size(); index++) {
                validate(catalog, "agentx.connectors.http.openapi-write[" + index + "]",
                    http.getOpenapiWrite().get(index).getAllowedRoles());
            }
        }
    }

    private static void validateMcp(RoleCatalog catalog, McpConnectorProperties mcp) {
        if (mcp.getServers() == null) {
            return;
        }
        for (int index = 0; index < mcp.getServers().size(); index++) {
            validate(catalog, "agentx.connectors.mcp.servers[" + index + "]",
                mcp.getServers().get(index).getAllowedRoles());
        }
    }

    private static void validateAccessPolicy(
        RoleCatalog catalog, ConnectorAccessPolicyProperties properties
    ) {
        if (properties.getRules() == null) {
            return;
        }
        for (int index = 0; index < properties.getRules().size(); index++) {
            validate(catalog, "agentx.connectors.access-policy.rules[" + index + "].roles",
                properties.getRules().get(index).getRoles());
        }
    }

    private static void validate(RoleCatalog catalog, String location, List<String> roles) {
        try {
            catalog.requireAllowed(roles);
        } catch (PlatformException invalid) {
            throw new IllegalArgumentException(
                location + " references a role outside agentx.security.allowed-roles");
        }
    }
}
