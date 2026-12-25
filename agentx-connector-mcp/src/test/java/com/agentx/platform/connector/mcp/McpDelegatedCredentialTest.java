package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpDelegatedCredentialTest {

    @Test
    void delegatedCredentialReplacesStaticHeaderForCallsOnly() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(
                    tool("lookup_customer", "Lookup"),
                    tool("create_note", "Create")),
                null);
            List<String> lookups = new CopyOnWriteArrayList<>();
            DelegatedCredentialProvider provider = (context, toolName) -> {
                lookups.add(context.tenantId() + ":" + context.workspaceId() + ":"
                    + context.externalUserId() + ":" + toolName);
                return Optional.of(new DelegatedCredential(
                    "Bearer delegated-" + context.externalUserId()));
            };
            McpServerConfig config = config(server.url(), "Authorization");
            McpConnector connector = new McpConnector(List.of(config), Set.of(), provider);

            assertEquals(3, server.requests().size());
            for (int index = 0; index < 3; index++) {
                assertEquals("Bearer bootstrap-token",
                    server.requests().get(index).header("Authorization"));
            }

            ReadOnlyTool readTool = connector.readOnlyToolProvider()
                .toolsFor(requestWithRoles(Set.of("sales"))).get(0);
            ToolResult lookup = readTool.invoke(new ToolInvocation(
                "call-1", "lookup_customer", Map.of("id", "42"), context("alice")));
            assertTrue(lookup.success(), lookup.content());
            assertEquals("MCP result for lookup_customer", lookup.content());
            assertEquals(List.of("tenant-a:workspace-1:alice:lookup_customer"), lookups);
            assertEquals("Bearer delegated-alice",
                lastRequest(server).header("Authorization"));
            assertEquals("synthetic-extra-static",
                lastRequest(server).header("X-Api-Key"));
            assertEquals("Bearer bootstrap-token",
                server.requests().get(0).header("Authorization"));

            WriteTool writeTool = connector.writeToolProvider()
                .toolsFor(requestWithRoles(Set.of("sales"))).get(0);
            ToolResult created = writeTool.invoke(new ToolInvocation(
                "call-2", "create_note", Map.of("text", "hi"), context("bob"), "approval-9"));
            assertTrue(created.success(), created.content());
            assertEquals("Bearer delegated-bob",
                lastRequest(server).header("Authorization"));
            assertEquals("synthetic-extra-static",
                lastRequest(server).header("X-Api-Key"));
            assertEquals("tenant-a:workspace-1:bob:create_note", lookups.get(1));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>)
                lastRequest(server).json().get("params");
            assertEquals(Map.of("agentx/idempotencyKey", "approval-9"), params.get("_meta"));
        }
    }

    @Test
    void missingOrFailingCredentialFailsBeforeUpstreamContactWithoutLeaking() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(tool("lookup_customer", "Lookup"), tool("create_note", "Create")), null);
            DelegatedCredentialProvider provider = (context, toolName) -> {
                if ("boom".equals(context.externalUserId())) {
                    throw new IllegalStateException("SECRET provider failure text");
                }
                return Optional.empty();
            };
            McpServerConfig config = config(server.url(), "Authorization");
            McpConnector connector = new McpConnector(List.of(config), Set.of(), provider);
            ReadOnlyTool readTool = connector.readOnlyToolProvider()
                .toolsFor(requestWithRoles(Set.of("sales"))).get(0);
            int before = server.requests().size();

            ToolResult missing = readTool.invoke(new ToolInvocation(
                "call-1", "lookup_customer", Map.of(), context("alice")));
            assertFalse(missing.success());
            assertEquals("No delegated credential available", missing.content());
            assertEquals(before, server.requests().size());

            ToolResult failure = readTool.invoke(new ToolInvocation(
                "call-2", "lookup_customer", Map.of(), context("boom")));
            assertFalse(failure.success());
            assertEquals("No delegated credential available", failure.content());
            assertFalse(failure.content().contains("SECRET"));
            assertEquals(before, server.requests().size());

            McpClient directClient = new McpClient(config);
            directClient.initialize();
            int afterInit = server.requests().size();
            ToolResult direct = directClient.callTool("lookup_customer", Map.of(), null);
            assertFalse(direct.success());
            assertEquals("No delegated credential available", direct.content());
            assertEquals(afterInit, server.requests().size());
        }
    }

    @Test
    void credentialHeaderRequiresProviderAndValidHeaderName() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(tool("lookup_customer", "Lookup"), tool("create_note", "Create")), null);
            McpServerConfig config = config(server.url(), "Authorization");

            IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> new McpConnector(List.of(config), Set.of()));
            assertTrue(missing.getMessage().contains(
                "credential-header but no DelegatedCredentialProvider"), missing.getMessage());
            assertTrue(server.requests().isEmpty());

            McpConnector withProvider = new McpConnector(
                List.of(config), Set.of(),
                (context, toolName) -> Optional.of(new DelegatedCredential("Bearer synthetic")));
            assertEquals(1, withProvider.readOnlyToolProvider()
                .toolsFor(requestWithRoles(Set.of("sales"))).size());

            assertThrows(IllegalArgumentException.class,
                () -> config(server.url(), "Bad Header"));
            assertThrows(IllegalArgumentException.class,
                () -> config(server.url(), "Content-Type"));
            assertThrows(IllegalArgumentException.class,
                () -> config(server.url(), "  "));
        }
    }

    private static McpTestServer.Recorded lastRequest(McpTestServer server) {
        return server.requests().get(server.requests().size() - 1);
    }

    private static ToolInvocationContext context(String user) {
        return new ToolInvocationContext(
            "run_mcp_delegation", "sess_mcp_delegation", "tenant-a", "workspace-1",
            user, "agent-1");
    }

    private static RuntimeRequest requestWithRoles(Set<String> roles) {
        return new RuntimeRequest(
            "run_mcp_delegation", "sess_mcp_delegation", "tenant-a", "workspace-1", "alice",
            "agent-1", "hello", Map.of(), List.of(), roles);
    }

    private static McpServerConfig config(String url, String credentialHeader) {
        return new McpServerConfig(
            "crm",
            URI.create(url),
            Map.of(
                "Authorization", "Bearer bootstrap-token",
                "X-Api-Key", "synthetic-extra-static"),
            Set.of("lookup_customer", "create_note"),
            Set.of("lookup_customer"),
            Set.of("tenant-a"),
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of("sales"),
            Duration.ofSeconds(2),
            Duration.ofSeconds(3),
            64 * 1024,
            credentialHeader
        );
    }

    private static Map<String, Object> tool(String name, String description) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("inputSchema", Map.of(
            "type", "object",
            "properties", Map.of("text", Map.of("type", "string"))));
        return tool;
    }
}
