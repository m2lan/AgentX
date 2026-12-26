package com.agentx.platform.server.web;

import com.agentx.platform.connector.mcp.McpConnector;
import com.agentx.platform.connector.mcp.McpRefreshResult;
import com.agentx.platform.connector.mcp.McpRefreshStatus;
import com.agentx.platform.connector.mcp.McpToolCatalogEntry;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.McpRefreshStatusView;
import com.agentx.platform.protocol.McpRefreshView;
import com.agentx.platform.protocol.McpToolView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Admin-only explicit refresh of the MCP tool allowlist catalog. This only
 * re-discovers the configured servers' tools; it never edits configuration,
 * grants new scopes or invokes a tool.
 */
@RestController
@RequestMapping("/v1/admin/connectors/mcp")
public class McpConnectorAdminController {

    private static final Logger log = LoggerFactory.getLogger(McpConnectorAdminController.class);

    private final AdminKeyVerifier adminKeys;
    private final ObjectProvider<McpConnector> connectors;

    public McpConnectorAdminController(
        AdminKeyVerifier adminKeys,
        ObjectProvider<McpConnector> connectors
    ) {
        this.adminKeys = adminKeys;
        this.connectors = connectors;
    }

    @PostMapping("/refresh")
    public McpRefreshView refresh(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        McpConnector connector = connectors.getIfAvailable();
        if (connector == null) {
            throw PlatformException.notFound("MCP connector is not enabled");
        }
        try {
            McpRefreshResult result = connector.refreshTools();
            return new McpRefreshView(
                true, result.servers(), result.readOnlyTools(), result.writeTools());
        } catch (RuntimeException failure) {
            log.warn("MCP tool refresh failed ({})", failure.getClass().getSimpleName());
            throw PlatformException.internal("MCP tool refresh failed", null);
        }
    }

    @GetMapping("/status")
    public McpRefreshStatusView status(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        McpConnector connector = connectors.getIfAvailable();
        if (connector == null) {
            throw PlatformException.notFound("MCP connector is not enabled");
        }
        McpRefreshStatus status = connector.refreshStatus();
        return new McpRefreshStatusView(
            status.servers(),
            status.readOnlyTools(),
            status.writeTools(),
            status.lastAttemptAt(),
            status.lastSuccessAt(),
            status.lastFailureAt(),
            status.lastError()
        );
    }

    @GetMapping("/tools")
    public List<McpToolView> tools(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        McpConnector connector = connectors.getIfAvailable();
        if (connector == null) {
            throw PlatformException.notFound("MCP connector is not enabled");
        }
        return connector.toolCatalog().stream()
            .map(tool -> new McpToolView(
                tool.serverName(), tool.toolName(), tool.readOnly()))
            .toList();
    }
}
