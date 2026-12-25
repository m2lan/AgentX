package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.tool.ToolResult;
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

class McpClientTest {

    @Test
    void handshakeListsPaginatedToolsAndHandlesJsonAndSseResponses() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("id", Map.of("type", "string")));
            server.handler(request -> {
                String method = request.rpcMethod();
                if ("initialize".equals(method)) {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("protocolVersion", "2025-06-18");
                    result.put("capabilities", Map.of("tools", Map.of()));
                    result.put("serverInfo", Map.of("name", "fake-mcp", "version", "1.0"));
                    return server.resultReply(request, result)
                        .withHeader("Mcp-Session-Id", "sess-1");
                }
                if ("notifications/initialized".equals(method)) {
                    return McpTestServer.Reply.empty(202);
                }
                if ("tools/list".equals(method)) {
                    Object params = request.json().get("params");
                    Object cursor = params instanceof Map<?, ?> map ? map.get("cursor") : null;
                    if (cursor == null) {
                        Map<String, Object> result = new LinkedHashMap<>();
                        result.put("tools", List.of(
                            tool("tool_a", "A tool", schema),
                            tool("tool_b", null, schema)));
                        result.put("nextCursor", "cursor-2");
                        return server.resultReply(request, result);
                    }
                    if ("cursor-2".equals(cursor)) {
                        McpTestServer.Reply reply = server.resultReply(
                            request, Map.of("tools", List.of(tool("tool_c", "C tool", schema))));
                        return McpTestServer.Reply.sse(
                            ": heartbeat\n\n"
                                + "event: message\ndata: {\"jsonrpc\":\"2.0\","
                                + "\"method\":\"notifications/progress\",\"params\":{}}\n\n"
                                + "event: message\ndata: " + reply.body() + "\n\n");
                    }
                }
                return server.errorReply(request, -32601, "bad method");
            });

            McpClient client = new McpClient(config(
                server.url(), "tool_a", "tool_b", "tool_c"));
            client.initialize();
            List<McpToolInfo> tools = client.listTools();

            assertEquals(List.of("tool_a", "tool_b", "tool_c"),
                tools.stream().map(McpToolInfo::name).toList());
            assertEquals("A tool", tools.get(0).description());
            assertNull(tools.get(1).description());
            assertEquals("object", tools.get(0).inputSchema().get("type"));

            List<McpTestServer.Recorded> requests = server.requests();
            assertEquals(4, requests.size());
            McpTestServer.Recorded init = requests.get(0);
            assertEquals("initialize", init.rpcMethod());
            assertEquals("Bearer synthetic-mcp-token", init.header("Authorization"));
            assertEquals("application/json", init.header("Content-Type"));
            assertTrue(init.header("Accept").contains("application/json"));
            assertTrue(init.header("Accept").contains("text/event-stream"));
            assertNull(init.header("Mcp-Session-Id"));
            assertNull(init.header("MCP-Protocol-Version"));
            assertEquals("2.0", init.json().get("jsonrpc"));
            @SuppressWarnings("unchecked")
            Map<String, Object> initParams = (Map<String, Object>) init.json().get("params");
            assertEquals("2025-06-18", initParams.get("protocolVersion"));
            assertEquals(Map.of(), initParams.get("capabilities"));
            @SuppressWarnings("unchecked")
            Map<String, Object> clientInfo = (Map<String, Object>) initParams.get("clientInfo");
            assertEquals("agentx-platform", clientInfo.get("name"));
            assertNotNull(clientInfo.get("version"));

            McpTestServer.Recorded initialized = requests.get(1);
            assertEquals("notifications/initialized", initialized.rpcMethod());
            assertFalse(initialized.json().containsKey("id"));
            assertEquals("sess-1", initialized.header("Mcp-Session-Id"));
            assertEquals("2025-06-18", initialized.header("MCP-Protocol-Version"));

            McpTestServer.Recorded firstPage = requests.get(2);
            assertEquals("tools/list", firstPage.rpcMethod());
            assertEquals("sess-1", firstPage.header("Mcp-Session-Id"));
            assertEquals("2025-06-18", firstPage.header("MCP-Protocol-Version"));

            McpTestServer.Recorded secondPage = requests.get(3);
            @SuppressWarnings("unchecked")
            Map<String, Object> secondParams =
                (Map<String, Object>) secondPage.json().get("params");
            assertEquals("cursor-2", secondParams.get("cursor"));
        }
    }

    @Test
    void mapsToolCallArgumentsContentAndStableFailuresWithoutLeakingText() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            Map<String, Object> schema = Map.of("type", "object");
            server.installSimpleMcp("2025-06-18", "sess-1",
                List.of(
                    tool("lookup", "Lookup", schema),
                    tool("fail", "Fail", schema),
                    tool("rpc_error", "Rpc error", schema),
                    tool("structured", "Structured", schema),
                    tool("empty", "Empty", schema)),
                request -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> params =
                        (Map<String, Object>) request.json().get("params");
                    String name = (String) params.get("name");
                    return switch (name) {
                        case "lookup" -> server.resultReply(request, Map.of(
                            "content", List.of(
                                Map.of("type", "text", "text", "first"),
                                Map.of("type", "image", "data", "ignored", "mimeType", "image/png"),
                                Map.of("type", "text", "text", "second")),
                            "isError", false));
                        case "fail" -> server.resultReply(request, Map.of(
                            "content", List.of(Map.of(
                                "type", "text", "text", "SECRET upstream detail")),
                            "isError", true));
                        case "rpc_error" -> server.errorReply(
                            request, -32000, "SECRET rpc error text");
                        case "structured" -> server.resultReply(request, Map.of(
                            "content", List.of(),
                            "structuredContent", Map.of("total", 3, "status", "ok")));
                        default -> server.resultReply(request, Map.of(
                            "content", List.of(Map.of(
                                "type", "image", "data", "ignored", "mimeType", "image/png"))));
                    };
                });

            McpClient client = new McpClient(config(
                server.url(), "lookup", "fail", "rpc_error", "structured", "empty"));
            client.initialize();

            ToolResult lookup = client.callTool("lookup", Map.of("id", "42"), null);
            assertTrue(lookup.success());
            assertEquals("first\nsecond", lookup.content());
            @SuppressWarnings("unchecked")
            Map<String, Object> firstParams = (Map<String, Object>)
                server.requests().get(2).json().get("params");
            assertEquals("lookup", firstParams.get("name"));
            assertEquals(Map.of("id", "42"), firstParams.get("arguments"));
            assertFalse(firstParams.containsKey("_meta"));

            ToolResult approved = client.callTool(
                "lookup", Map.of("id", "43"), "approval-key-123");
            assertTrue(approved.success());
            @SuppressWarnings("unchecked")
            Map<String, Object> approvedParams = (Map<String, Object>)
                server.requests().get(3).json().get("params");
            assertEquals(Map.of("agentx/idempotencyKey", "approval-key-123"),
                approvedParams.get("_meta"));

            ToolResult failed = client.callTool("fail", Map.of(), null);
            assertFalse(failed.success());
            assertEquals("MCP tool call failed", failed.content());
            assertFalse(failed.content().contains("SECRET"));

            ToolResult rpcError = client.callTool("rpc_error", Map.of(), null);
            assertFalse(rpcError.success());
            assertEquals("MCP tool call failed", rpcError.content());
            assertFalse(rpcError.content().contains("SECRET"));

            ToolResult structured = client.callTool("structured", Map.of(), null);
            assertTrue(structured.success());
            assertTrue(structured.content().contains("\"total\":3"));
            assertTrue(structured.content().contains("\"status\":\"ok\""));

            ToolResult noText = client.callTool("empty", Map.of(), null);
            assertFalse(noText.success());
            assertEquals("MCP tool returned no text content", noText.content());
        }
    }

    @Test
    void rejectsUnsupportedProtocolVersionsHttpErrorsAndRedirects() throws Exception {
        try (McpTestServer server = new McpTestServer()) {
            server.handler(request -> server.resultReply(request,
                Map.of("protocolVersion", "1999-01-01")));
            RuntimeException version = assertThrows(RuntimeException.class,
                () -> new McpClient(config(server.url(), "tool_a")).initialize());
            assertTrue(version.getMessage().contains("unsupported protocol version"),
                version.getMessage());
        }

        try (McpTestServer server = new McpTestServer()) {
            server.handler(request -> new McpTestServer.Reply(
                500, "text/plain", "SECRET upstream body", Map.of()));
            RuntimeException http = assertThrows(RuntimeException.class,
                () -> new McpClient(config(server.url(), "tool_a")).initialize());
            assertTrue(http.getMessage().contains("HTTP status 500"), http.getMessage());
            assertFalse(http.getMessage().contains("SECRET"));
        }

        try (McpTestServer server = new McpTestServer();
             McpTestServer target = new McpTestServer()) {
            server.handler(request -> new McpTestServer.Reply(
                302, "text/plain", "", Map.of("Location", target.url())));
            RuntimeException redirect = assertThrows(RuntimeException.class,
                () -> new McpClient(config(server.url(), "tool_a")).initialize());
            assertTrue(redirect.getMessage().contains("HTTP status 302"), redirect.getMessage());
            assertTrue(target.requests().isEmpty());
        }
    }

    @Test
    void rejectsDuplicateNamesAndRepeatedPaginationCursors() throws Exception {
        Map<String, Object> schema = Map.of("type", "object");
        try (McpTestServer server = new McpTestServer()) {
            server.handler(request -> switch (request.rpcMethod()) {
                case "initialize" -> server.resultReply(request,
                    Map.of("protocolVersion", "2025-06-18"));
                case "notifications/initialized" -> McpTestServer.Reply.empty(202);
                case "tools/list" -> server.resultReply(request, Map.of(
                    "tools", List.of(tool("tool_a", "a", schema), tool("tool_a", "b", schema))));
                default -> server.errorReply(request, -32601, "bad method");
            });
            McpClient client = new McpClient(config(server.url(), "tool_a"));
            client.initialize();
            RuntimeException duplicate = assertThrows(RuntimeException.class, client::listTools);
            assertTrue(duplicate.getMessage().contains("duplicate tool name"),
                duplicate.getMessage());
        }

        try (McpTestServer server = new McpTestServer()) {
            server.handler(request -> switch (request.rpcMethod()) {
                case "initialize" -> server.resultReply(request,
                    Map.of("protocolVersion", "2025-06-18"));
                case "notifications/initialized" -> McpTestServer.Reply.empty(202);
                case "tools/list" -> {
                    Object params = request.json().get("params");
                    Object cursor = params instanceof Map<?, ?> map ? map.get("cursor") : null;
                    yield server.resultReply(request, Map.of(
                        "tools", cursor == null
                            ? List.of(tool("tool_a", "a", schema)) : List.of(),
                        "nextCursor", "same-cursor"));
                }
                default -> server.errorReply(request, -32601, "bad method");
            });
            McpClient client = new McpClient(config(server.url(), "tool_a"));
            client.initialize();
            RuntimeException cursor = assertThrows(RuntimeException.class, client::listTools);
            assertTrue(cursor.getMessage().contains("repeated nextCursor"), cursor.getMessage());
        }
    }

    private static McpServerConfig config(String url, String... allowedTools) {
        return new McpServerConfig(
            "fake",
            URI.create(url),
            Map.of("Authorization", "Bearer synthetic-mcp-token"),
            new LinkedHashSet<>(List.of(allowedTools)),
            Set.of(),
            Set.of("tenant-a"),
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of("sales"),
            Duration.ofSeconds(2),
            Duration.ofSeconds(3),
            64 * 1024
        );
    }

    private static Map<String, Object> tool(
        String name,
        String description,
        Map<String, Object> schema
    ) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        if (description != null) {
            tool.put("description", description);
        }
        tool.put("inputSchema", schema);
        return tool;
    }
}
