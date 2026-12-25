package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Opt-in acceptance against the official MCP TypeScript SDK's Streamable HTTP
 * server (acceptance/mcp-sdk/server.mjs). The class name intentionally does
 * not match Maven's default *Test patterns; run it explicitly through
 * scripts/verify-mcp-sdk-acceptance.ps1. This is a local independent protocol
 * peer, not a production external MCP server.
 */
class OfficialMcpSdkAcceptance {

    @Test
    void acceptsTheOfficialSdkServerAndCallsItsReadAndWriteTools() {
        String url = System.getenv("AGENTX_MCP_SDK_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(),
            "AGENTX_MCP_SDK_URL is not set; run scripts/verify-mcp-sdk-acceptance.ps1");

        McpServerConfig config = new McpServerConfig(
            "sdk-acceptance",
            URI.create(url),
            Map.of(),
            Set.of("sdk_echo", "sdk_write_note"),
            Set.of("sdk_echo"),
            Set.of("tenant-a"),
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of(),
            Duration.ofSeconds(5),
            Duration.ofSeconds(10),
            200_000
        );
        McpConnector connector = new McpConnector(List.of(config), Set.of(), null);
        RuntimeRequest request = new RuntimeRequest(
            "run_sdk", "sess_sdk", "tenant-a", "workspace-1", "alice", "agent-1",
            "acceptance", Map.of());
        ToolInvocationContext context = new ToolInvocationContext(
            "run_sdk", "sess_sdk", "tenant-a", "workspace-1", "alice", "agent-1");

        List<ReadOnlyTool> readTools = connector.readOnlyToolProvider().toolsFor(request);
        assertEquals(List.of("sdk_echo"), readTools.stream()
            .map(tool -> tool.descriptor().name()).toList());
        ToolResult echo = readTools.get(0).invoke(new ToolInvocation(
            "call_sdk_echo", "sdk_echo", Map.of("text", "hello-agentx"), context));
        assertTrue(echo.success(), echo.content());
        assertEquals("sdk-echo:hello-agentx", echo.content().trim());

        List<WriteTool> writeTools = connector.writeToolProvider().toolsFor(request);
        assertEquals(List.of("sdk_write_note"), writeTools.stream()
            .map(tool -> tool.descriptor().name()).toList());
        ToolResult stored = writeTools.get(0).invoke(new ToolInvocation(
            "call_sdk_write", "sdk_write_note", Map.of("note", "from-agentx"), context));
        assertTrue(stored.success(), stored.content());
        assertEquals("stored:from-agentx", stored.content().trim());
    }
}
