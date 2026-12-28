package com.agentx.platform.server.console;

import com.agentx.platform.connector.mcp.McpConnector;
import com.agentx.platform.connector.mcp.McpToolCatalogEntry;
import com.agentx.platform.core.agent.ReadOnlyToolCatalog;
import com.agentx.platform.server.config.HttpConnectorProperties;
import com.agentx.platform.server.config.McpConnectorProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read-only catalog derived from the same administrator-configured connector
 * snapshots the runtime uses. It never invokes or discovers tools on demand.
 * The catalog is limited to the authenticated console session's tenant and
 * workspace and optionally one agent.
 */
public final class ConfiguredReadOnlyToolCatalog implements ReadOnlyToolCatalog {

    private final HttpConnectorProperties http;
    private final McpConnectorProperties mcp;
    private final McpConnector mcpConnector;

    public ConfiguredReadOnlyToolCatalog(
        HttpConnectorProperties http,
        McpConnectorProperties mcp,
        McpConnector mcpConnector
    ) {
        this.http = http;
        this.mcp = mcp;
        this.mcpConnector = mcpConnector;
    }

    @Override
    public List<Entry> entries(String tenantId, String workspaceId, String agentId) {
        Map<String, Entry> byName = new LinkedHashMap<>();
        if (http != null) {
            for (HttpConnectorProperties.Tool tool : http.getTools()) {
                if (tool != null && inScope(
                    tool.getAllowedTenants(), tool.getAllowedWorkspaces(),
                    tool.getAllowedAgents(), tenantId, workspaceId, agentId)) {
                    add(byName, tool.getName(), "http", true);
                }
            }
            for (HttpConnectorProperties.WriteTool tool : http.getWriteTools()) {
                if (tool != null && inScope(
                    tool.getAllowedTenants(), tool.getAllowedWorkspaces(),
                    tool.getAllowedAgents(), tenantId, workspaceId, agentId)) {
                    add(byName, tool.getName(), "http", false);
                }
            }
            for (HttpConnectorProperties.OpenApi source : http.getOpenapi()) {
                if (source != null && inScope(
                    source.getAllowedTenants(), source.getAllowedWorkspaces(),
                    source.getAllowedAgents(), tenantId, workspaceId, agentId)) {
                    for (String operationId : source.getAllowedOperationIds()) {
                        add(byName, operationId, "openapi", true);
                    }
                }
            }
            for (HttpConnectorProperties.OpenApiWrite source : http.getOpenapiWrite()) {
                if (source != null && inScope(
                    source.getAllowedTenants(), source.getAllowedWorkspaces(),
                    source.getAllowedAgents(), tenantId, workspaceId, agentId)) {
                    for (String operationId : source.getAllowedOperationIds()) {
                        add(byName, operationId, "openapi", false);
                    }
                }
            }
        }
        if (mcp != null && mcpConnector != null) {
            Map<String, McpConnectorProperties.Server> servers = new LinkedHashMap<>();
            for (McpConnectorProperties.Server server : mcp.getServers()) {
                if (server != null && server.getName() != null) {
                    servers.put(server.getName(), server);
                }
            }
            for (McpToolCatalogEntry tool : mcpConnector.toolCatalog()) {
                McpConnectorProperties.Server server = servers.get(tool.serverName());
                if (server == null) {
                    continue;
                }
                if (inScope(
                    server.getAllowedTenants(), server.getAllowedWorkspaces(),
                    server.getAllowedAgents(), tenantId, workspaceId, agentId)) {
                    add(byName, tool.toolName(), "mcp", tool.readOnly());
                }
            }
        }
        return List.copyOf(byName.values());
    }

    private static void add(
        Map<String, Entry> byName,
        String name,
        String source,
        boolean readOnly
    ) {
        if (name == null || name.isBlank()) {
            return;
        }
        byName.putIfAbsent(
            name.toLowerCase(Locale.ROOT),
            new Entry(name, source, readOnly)
        );
    }

    private static boolean inScope(
        List<String> tenants,
        List<String> workspaces,
        List<String> agents,
        String tenantId,
        String workspaceId,
        String agentId
    ) {
        if (tenants == null || tenants.isEmpty() || !tenants.contains(tenantId)) {
            return false;
        }
        if (workspaces != null && !workspaces.isEmpty()
            && !workspaces.contains(workspaceId)) {
            return false;
        }
        if (agents != null && !agents.isEmpty()
            && (agentId == null || !agents.contains(agentId))) {
            return false;
        }
        return true;
    }
}
