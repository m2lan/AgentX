package com.agentx.platform.server.web;

import com.agentx.platform.connector.mcp.McpRefreshScheduler;
import com.agentx.platform.protocol.McpScheduleView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only read-only MCP refresh schedule configuration view.
 */
@RestController
@RequestMapping("/v1/admin/connectors/mcp")
public class McpScheduleController {

    private final AdminKeyVerifier adminKeys;
    private final Environment environment;
    private final ObjectProvider<McpRefreshScheduler> schedulers;

    public McpScheduleController(
        AdminKeyVerifier adminKeys,
        Environment environment,
        ObjectProvider<McpRefreshScheduler> schedulers
    ) {
        this.adminKeys = adminKeys;
        this.environment = environment;
        this.schedulers = schedulers;
    }

    @GetMapping("/schedule")
    public McpScheduleView schedule(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        return new McpScheduleView(
            environment.getProperty(
                "agentx.connectors.mcp.enabled", Boolean.class, false),
            environment.getProperty(
                "agentx.connectors.mcp.refresh.enabled", Boolean.class, false),
            environment.getProperty(
                "agentx.connectors.mcp.refresh.interval-ms", Long.class, 60_000L),
            schedulers.getIfAvailable() != null
        );
    }
}
