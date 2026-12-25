package com.agentx.platform.server.config;

import com.agentx.platform.connector.mcp.McpConnector;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpConnectorConfigurationTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Map<String, Object>> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String serverUrl;

    @BeforeEach
    void startMcpServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/mcp", this::handleMcp);
        server.start();
        serverUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp";
    }

    @AfterEach
    void stopMcpServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void bindsMcpConfigurationAndOnlyExposesAllowlistedToolsByRoleAndTenant() {
        Map<String, Object> source = mcpSource();
        McpConnectorProperties properties = new Binder(
            new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.mcp", McpConnectorProperties.class)
            .get();

        assertEquals("crm", properties.getServers().get(0).getName());
        assertEquals(serverUrl, properties.getServers().get(0).getUrl());
        assertEquals(List.of("lookup_customer", "create_note"),
            properties.getServers().get(0).getAllowedTools());
        assertEquals(List.of("lookup_customer"),
            properties.getServers().get(0).getReadOnlyTools());

        McpConnector connector = McpConnectorConfiguration.buildConnector(properties, null);
        ReadOnlyToolProvider readProvider = connector.readOnlyToolProvider();
        WriteToolProvider writeProvider = connector.writeToolProvider();

        assertEquals(List.of("lookup_customer"),
            readProvider.toolsFor(requestWithRoles(Set.of("sales"))).stream()
                .map(tool -> tool.descriptor().name()).toList());
        assertEquals(List.of("create_note"),
            writeProvider.toolsFor(requestWithRoles(Set.of("sales"))).stream()
                .map(tool -> tool.descriptor().name()).toList());
        assertTrue(readProvider.toolsFor(requestWithRoles(Set.of("ops"))).isEmpty());
        assertTrue(writeProvider.toolsFor(requestWithRoles(Set.of("ops"))).isEmpty());
        assertTrue(readProvider.toolsFor(request("tenant-b", Set.of("sales"))).isEmpty());
        assertTrue(writeProvider.toolsFor(request("tenant-b", Set.of("sales"))).isEmpty());

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("mcp-connector-test", source));
            context.register(McpConnectorConfiguration.class);
            context.refresh();
            assertEquals(1, context.getBeansOfType(McpConnector.class).size());
            assertEquals(1, context.getBeansOfType(ReadOnlyToolProvider.class).size());
            assertEquals(1, context.getBeansOfType(WriteToolProvider.class).size());
        }
    }

    @Test
    void rejectsMcpToolNamesThatCollideWithHttpConnectorNamesBeforeContactingTheServer() {
        McpConnectorProperties properties = new Binder(
            new MapConfigurationPropertySource(mcpSource()))
            .bind("agentx.connectors.mcp", McpConnectorProperties.class)
            .get();
        HttpConnectorProperties http = new HttpConnectorProperties();
        HttpConnectorProperties.Tool tool = new HttpConnectorProperties.Tool();
        tool.setName("LOOKUP_CUSTOMER");
        http.getTools().add(tool);

        IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
            () -> McpConnectorConfiguration.buildConnector(properties, http));
        assertTrue(duplicate.getMessage().contains("Duplicate connector/MCP tool name"),
            duplicate.getMessage());
    }

    @Test
    void failsFastForEmptyServersAndInvalidServerConfiguration() {
        McpConnectorProperties empty = new McpConnectorProperties();
        empty.setEnabled(true);
        IllegalStateException noServers = assertThrows(IllegalStateException.class,
            () -> McpConnectorConfiguration.buildConnector(empty, null));
        assertTrue(noServers.getMessage().contains("at least one configured server"),
            noServers.getMessage());

        Map<String, Object> source = mcpSource();
        source.remove("agentx.connectors.mcp.servers[0].allowed-tenants[0]");
        McpConnectorProperties invalid = new Binder(
            new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.mcp", McpConnectorProperties.class)
            .get();
        IllegalArgumentException tenant = assertThrows(IllegalArgumentException.class,
            () -> McpConnectorConfiguration.buildConnector(invalid, null));
        assertTrue(tenant.getMessage().contains(
            "Invalid agentx.connectors.mcp server 'crm'"), tenant.getMessage());
        assertTrue(tenant.getMessage().contains("allowedTenants"), tenant.getMessage());
    }

    @Test
    void bindsCredentialHeaderAndRequiresADelegatedCredentialProvider() {
        Map<String, Object> source = mcpSource();
        source.put("agentx.connectors.mcp.servers[0].credential-header", "Authorization");
        McpConnectorProperties properties = new Binder(
            new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.mcp", McpConnectorProperties.class)
            .get();
        assertEquals("Authorization", properties.getServers().get(0).getCredentialHeader());

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
            () -> McpConnectorConfiguration.buildConnector(properties, null));
        assertTrue(missing.getMessage().contains("DelegatedCredentialProvider"),
            missing.getMessage());

        DelegatedCredentialProvider provider = (context, toolName) ->
            Optional.of(new DelegatedCredential("Bearer synthetic-delegated-credential"));
        McpConnector connector = McpConnectorConfiguration.buildConnector(properties, null, provider);
        assertEquals(1, connector.readOnlyToolProvider()
            .toolsFor(requestWithRoles(Set.of("sales"))).size());
        assertEquals(1, connector.writeToolProvider()
            .toolsFor(requestWithRoles(Set.of("sales"))).size());
    }

    private Map<String, Object> mcpSource() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.mcp.enabled", "true");
        source.put("agentx.connectors.mcp.servers[0].name", "crm");
        source.put("agentx.connectors.mcp.servers[0].url", serverUrl);
        source.put("agentx.connectors.mcp.servers[0].headers.Authorization",
            "Bearer synthetic-mcp-config-token");
        source.put("agentx.connectors.mcp.servers[0].allowed-tools[0]", "lookup_customer");
        source.put("agentx.connectors.mcp.servers[0].allowed-tools[1]", "create_note");
        source.put("agentx.connectors.mcp.servers[0].read-only-tools[0]", "lookup_customer");
        source.put("agentx.connectors.mcp.servers[0].allowed-tenants[0]", "tenant-a");
        source.put("agentx.connectors.mcp.servers[0].allowed-roles[0]", "sales");
        return source;
    }

    private void handleMcp(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, Object> request;
        try {
            request = json.readValue(body, new TypeReference<Map<String, Object>>() {
            });
        } catch (RuntimeException e) {
            request = Map.of();
        }
        requests.add(request);
        String method = request.get("method") instanceof String value ? value : "";
        if ("notifications/initialized".equals(method)) {
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
            return;
        }
        Map<String, Object> result;
        if ("initialize".equals(method)) {
            result = Map.of(
                "protocolVersion", "2025-06-18",
                "capabilities", Map.of("tools", Map.of()),
                "serverInfo", Map.of("name", "fake-mcp", "version", "1.0"));
            exchange.getResponseHeaders().set("Mcp-Session-Id", "synthetic-session");
        } else if ("tools/list".equals(method)) {
            List<Map<String, Object>> tools = List.of(
                tool("lookup_customer", "Lookup customer", Map.of("readOnlyHint", false)),
                tool("create_note", "Create note", Map.of("readOnlyHint", true)),
                tool("secret_admin", "Admin", Map.of("readOnlyHint", true)));
            result = Map.of("tools", tools);
        } else if ("tools/call".equals(method)) {
            result = Map.of(
                "content", List.of(Map.of("type", "text", "text", "ok")),
                "isError", false);
        } else {
            result = Map.of();
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", request.get("id"));
        response.put("result", result);
        byte[] bytes = json.writeValueAsBytes(response);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
        exchange.close();
    }

    private static Map<String, Object> tool(
        String name,
        String description,
        Map<String, Object> annotations
    ) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("inputSchema", Map.of(
            "type", "object",
            "properties", Map.of("id", Map.of("type", "string"))));
        tool.put("annotations", annotations);
        return tool;
    }

    private static RuntimeRequest requestWithRoles(Set<String> roles) {
        return request("tenant-a", roles);
    }

    private static RuntimeRequest request(String tenantId, Set<String> roles) {
        return new RuntimeRequest(
            "run_mcp_config", "sess_mcp_config", tenantId, "workspace-1", "alice",
            "agent-1", "hello", Map.of(), List.of(), roles);
    }
}
