package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import com.agentx.platform.core.tool.WriteToolProvider;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpConnectorTest {

    @Test
    void exposesOnlyAllowlistedToolsAndIgnoresServerReadOnlyHints() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("id", Map.of("type", "string")));
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(
                    tool("lookup_customer", "Lookup", schema, Map.of("readOnlyHint", false)),
                    tool("create_note", "Create", schema, Map.of("readOnlyHint", true)),
                    tool("secret_admin", "Secret", schema, Map.of("readOnlyHint", true))),
                null);

            McpServerConfig config = config(
                "crm", server.url(),
                new LinkedHashSet<>(List.of("lookup_customer", "create_note")),
                Set.of("lookup_customer"),
                Set.of("sales"));
            McpConnector connector = new McpConnector(List.of(config));
            ReadOnlyToolProvider readProvider = connector.readOnlyToolProvider();
            WriteToolProvider writeProvider = connector.writeToolProvider();

            assertEquals(List.of("lookup_customer"), names(readProvider, requestWith(Set.of("sales"))));
            assertEquals(List.of("create_note"), writeNames(writeProvider, requestWith(Set.of("sales"))));
            assertTrue(readProvider.toolsFor(requestWith(Set.of("ops"))).isEmpty());
            assertTrue(writeProvider.toolsFor(requestWith(Set.of("ops"))).isEmpty());
            assertTrue(readProvider.toolsFor(request("tenant-b", Set.of("sales"))).isEmpty());
            assertTrue(writeProvider.toolsFor(request("tenant-b", Set.of("sales"))).isEmpty());

            ToolInvocationContext context = new ToolInvocationContext(
                "run_mcp", "sess_mcp", "tenant-a", "workspace-1", "alice", "agent-1");
            ReadOnlyTool readTool = readProvider.toolsFor(requestWith(Set.of("sales"))).get(0);
            ToolResult lookup = readTool.invoke(new ToolInvocation(
                "call-1", "lookup_customer", Map.of("id", "42"), context));
            assertTrue(lookup.success());
            assertEquals("MCP result for lookup_customer", lookup.content());

            WriteTool writeTool = writeProvider.toolsFor(requestWith(Set.of("sales"))).get(0);
            ToolResult created = writeTool.invoke(new ToolInvocation(
                "call-2", "create_note", Map.of("id", "42"), context, "approval-key-1"));
            assertTrue(created.success());
            assertEquals("MCP result for create_note", created.content());

            McpTestServer.Recorded last = server.requests().get(server.requests().size() - 1);
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) last.json().get("params");
            assertEquals("create_note", params.get("name"));
            assertEquals(Map.of("id", "42"), params.get("arguments"));
            assertEquals(Map.of("agentx/idempotencyKey", "approval-key-1"), params.get("_meta"));

            ToolResult wrongName = readTool.invoke(new ToolInvocation(
                "call-3", "create_note", Map.of(), context));
            assertFalse(wrongName.success());
            assertEquals("Tool name does not match the configured tool", wrongName.content());
        }
    }

    @Test
    void failsFastForMissingAllowedToolsOverlappingNamesAndInvalidClassification()
        throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            Map<String, Object> schema = Map.of("type", "object");
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(tool("lookup_customer", "Lookup", schema, Map.of())), null);

            McpServerConfig missing = config(
                "crm", server.url(), Set.of("lookup_customer", "not_exposed"),
                Set.of("lookup_customer"), Set.of("sales"));
            IllegalArgumentException missingError = assertThrows(IllegalArgumentException.class,
                () -> new McpConnector(List.of(missing)));
            assertTrue(missingError.getMessage().contains(
                "does not expose allowed tool: not_exposed"), missingError.getMessage());

            IllegalArgumentException classification = assertThrows(
                IllegalArgumentException.class, () -> config(
                    "crm", server.url(), Set.of("lookup_customer"),
                    Set.of("not_allowed"), Set.of("sales")));
            assertTrue(classification.getMessage().contains("readOnlyTools must be a subset"),
                classification.getMessage());
        }
    }

    @Test
    void rejectsOverlappingMcpToolNamesAndNamesOwnedByHttpConnector() {
        McpServerConfig first = config(
            "crm-a", "http://127.0.0.1:1/mcp", Set.of("lookup_customer"),
            Set.of(), Set.of("sales"));
        McpServerConfig second = config(
            "crm-b", "http://127.0.0.1:1/mcp", Set.of("LOOKUP_CUSTOMER"),
            Set.of(), Set.of("sales"));

        IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
            () -> new McpConnector(List.of(first, second)));
        assertTrue(duplicate.getMessage().contains("Duplicate connector/MCP tool name"),
            duplicate.getMessage());

        McpServerConfig reservedCollision = config(
            "crm", "http://127.0.0.1:1/mcp", Set.of("lookup_customer"),
            Set.of(), Set.of("sales"));
        IllegalArgumentException reserved = assertThrows(IllegalArgumentException.class,
            () -> new McpConnector(List.of(reservedCollision), Set.of("LOOKUP_CUSTOMER")));
        assertTrue(reserved.getMessage().contains("Duplicate connector/MCP tool name"),
            reserved.getMessage());
    }

    @Test
    void explicitRefreshReplacesSnapshotAndFailureKeepsLastGoodTools() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            Map<String, Object> schema = Map.of("type", "object");
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(tool("lookup_customer", "First", schema, Map.of())), null);
            McpServerConfig config = config(
                "crm", server.url(), Set.of("lookup_customer"),
                Set.of("lookup_customer"), Set.of("sales"));
            McpConnector connector = new McpConnector(List.of(config));
            ReadOnlyToolProvider provider = connector.readOnlyToolProvider();
            McpRefreshStatus initial = connector.refreshStatus();
            assertEquals(1, initial.servers());
            assertEquals(1, initial.readOnlyTools());
            assertNotNull(initial.lastSuccessAt());
            assertNull(initial.lastError());
            assertEquals(List.of(new McpToolCatalogEntry("crm", "lookup_customer", true)),
                connector.toolCatalog());
            assertEquals("First", provider.toolsFor(requestWith(Set.of("sales")))
                .get(0).descriptor().description());

            server.installSimpleMcp("2025-06-18", "sess-2",
                List.of(tool("lookup_customer", "Second", schema, Map.of())), null);
            McpRefreshResult refreshed = connector.refreshTools();
            assertEquals(1, refreshed.servers());
            assertEquals(1, refreshed.readOnlyTools());
            assertEquals(0, refreshed.writeTools());
            McpRefreshStatus afterSuccess = connector.refreshStatus();
            assertEquals(1, afterSuccess.readOnlyTools());
            assertNull(afterSuccess.lastError());
            assertNotNull(afterSuccess.lastSuccessAt());
            assertEquals("Second", provider.toolsFor(requestWith(Set.of("sales")))
                .get(0).descriptor().description());

            server.installSimpleMcp("2025-06-18", "sess-3",
                List.of(tool("other_tool", "Other", schema, Map.of())), null);
            assertThrows(IllegalArgumentException.class, connector::refreshTools);
            McpRefreshStatus afterFailure = connector.refreshStatus();
            assertEquals(1, afterFailure.readOnlyTools());
            assertNotNull(afterFailure.lastAttemptAt());
            assertNotNull(afterFailure.lastFailureAt());
            assertEquals("IllegalArgumentException", afterFailure.lastError());
            assertEquals(List.of(new McpToolCatalogEntry("crm", "lookup_customer", true)),
                connector.toolCatalog());
            assertEquals("Second", provider.toolsFor(requestWith(Set.of("sales")))
                .get(0).descriptor().description());
        }
    }

    @Test
    void schedulerTickRefreshesCatalogAndIntervalIsBounded() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            Map<String, Object> schema = Map.of("type", "object");
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(tool("lookup_customer", "First", schema, Map.of())), null);
            McpConnector connector = new McpConnector(List.of(config(
                "crm", server.url(), Set.of("lookup_customer"),
                Set.of("lookup_customer"), Set.of("sales"))));
            ReadOnlyToolProvider provider = connector.readOnlyToolProvider();
            McpRefreshScheduler scheduler = new McpRefreshScheduler(connector, 60_000);

            server.installSimpleMcp("2025-06-18", "sess-2",
                List.of(tool("lookup_customer", "Scheduled", schema, Map.of())), null);
            scheduler.tick();
            assertEquals("Scheduled", provider.toolsFor(requestWith(Set.of("sales")))
                .get(0).descriptor().description());

            assertThrows(IllegalArgumentException.class,
                () -> new McpRefreshScheduler(connector, 999));
            scheduler.close();
            scheduler.close();
        }
    }

    private static List<String> names(ReadOnlyToolProvider provider, RuntimeRequest request) {
        return provider.toolsFor(request).stream()
            .map(tool -> tool.descriptor().name())
            .toList();
    }

    private static List<String> writeNames(WriteToolProvider provider, RuntimeRequest request) {
        return provider.toolsFor(request).stream()
            .map(tool -> tool.descriptor().name())
            .toList();
    }

    private static RuntimeRequest requestWith(Set<String> roles) {
        return request("tenant-a", roles);
    }

    private static RuntimeRequest request(String tenantId, Set<String> roles) {
        return new RuntimeRequest(
            "run_mcp", "sess_mcp", tenantId, "workspace-1", "alice", "agent-1",
            "hello", Map.of(), List.of(), roles);
    }

    private static McpServerConfig config(
        String name,
        String url,
        Set<String> allowedTools,
        Set<String> readOnlyTools,
        Set<String> roles
    ) {
        return new McpServerConfig(
            name,
            URI.create(url),
            Map.of(),
            allowedTools,
            readOnlyTools,
            Set.of("tenant-a"),
            Set.of(),
            Set.of(),
            Set.of(),
            roles,
            Duration.ofSeconds(2),
            Duration.ofSeconds(3),
            64 * 1024
        );
    }

    private static Map<String, Object> tool(
        String name,
        String description,
        Map<String, Object> schema,
        Map<String, Object> annotations
    ) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("inputSchema", schema);
        tool.put("annotations", annotations);
        return tool;
    }
}
