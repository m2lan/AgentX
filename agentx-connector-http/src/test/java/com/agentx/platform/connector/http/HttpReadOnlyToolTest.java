package com.agentx.platform.connector.http;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpReadOnlyToolTest {

    private HttpServer server;
    private int port;
    private final List<CapturedRequest> captured = new CopyOnWriteArrayList<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger redirectTargetHits = new AtomicInteger();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/customers", exchange -> {
            record(exchange);
            if (!"GET".equals(exchange.getRequestMethod())) {
                respond(exchange, 405, "method not allowed");
                return;
            }
            respond(exchange, 200, "{\"id\":\"42\",\"name\":\"Ada\"}");
        });
        server.createContext("/redirect", exchange -> {
            record(exchange);
            exchange.getResponseHeaders().add("Location", "/secret");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/secret", exchange -> {
            redirectTargetHits.incrementAndGet();
            respond(exchange, 200, "redirected-secret");
        });
        server.createContext("/large", exchange -> {
            record(exchange);
            respond(exchange, 200, "x".repeat(200));
        });
        server.createContext("/missing", exchange -> {
            record(exchange);
            respond(exchange, 404, "sensitive upstream body");
        });
        server.createContext("/slow", exchange -> {
            record(exchange);
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "late");
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsConfiguredHeadersAndOnlyDeclaredArguments() {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("status", "status");
        query.put("limit", "limit");
        Map<String, String> headers = new LinkedHashMap<>();
        String syntheticBearer = "Bearer " + String.join("-",
            "connector", "test", "credential", "0123456789", "abcdef");
        headers.put("Authorization", syntheticBearer);
        headers.put("X-Trace-Source", "agentx-test");
        HttpReadOnlyToolConfig config = config(
            "/customers/{customerId}", customerSchema(), query, headers, 2_000);
        HttpReadOnlyTool tool = new HttpReadOnlyTool(config);
        ToolInvocation invocation = invocation(
            "lookup_customer",
            Map.of("customerId", "42", "status", "active & waiting", "limit", 5));

        ToolResult result = tool.invoke(invocation);

        assertTrue(result.success(), result.content());
        assertTrue(result.content().contains("\"name\":\"Ada\""));
        assertEquals(1, requests.get());
        CapturedRequest request = captured.get(0);
        assertEquals("/customers/42", request.rawPath());
        assertEquals(
            "status=active%20%26%20waiting&limit=5",
            request.rawQuery());
        assertEquals(syntheticBearer, request.authorization());
        assertEquals("agentx-test", request.traceSource());
        assertEquals("active & waiting", decodeQueryValue(request.rawQuery(), "status"));
        assertFalse(config.toString().contains(syntheticBearer.substring("Bearer ".length())));
    }

    @Test
    void argumentValuesCannotChangeTheHostOrTraverseTheConfiguredPath() {
        HttpReadOnlyTool tool = new HttpReadOnlyTool(config(
            "/customers/{customerId}", customerSchema(), Map.of(), Map.of(), 2_000));

        ToolResult traversal = tool.invoke(invocation("lookup_customer", Map.of("customerId", "..")));
        ToolResult slash = tool.invoke(invocation(
            "lookup_customer", Map.of("customerId", "https://evil.example/orders")));
        ToolResult unknown = tool.invoke(invocation(
            "lookup_customer", Map.of("customerId", "42", "targetUrl", "http://evil.example")));
        ToolResult missing = tool.invoke(invocation("lookup_customer", Map.of()));
        ToolResult wrongType = tool.invoke(invocation(
            "lookup_customer", Map.of("customerId", 42)));

        assertFalse(traversal.success());
        assertTrue(traversal.content().contains("Invalid path argument"));
        assertFalse(slash.success());
        assertTrue(slash.content().contains("Invalid path argument"));
        assertFalse(unknown.success());
        assertEquals("Unknown tool argument", unknown.content());
        assertFalse(missing.success());
        assertTrue(missing.content().contains("Missing required argument"));
        assertFalse(wrongType.success());
        assertTrue(wrongType.content().contains("Invalid argument"));
        assertEquals(0, requests.get());
    }

    @Test
    void redirectsAreNotFollowed() {
        HttpReadOnlyTool tool = new HttpReadOnlyTool(config(
            "/redirect", Map.of("type", "object"), Map.of(), Map.of(), 2_000));

        ToolResult result = tool.invoke(invocation("lookup_customer", Map.of()));

        assertFalse(result.success());
        assertEquals("HTTP tool returned status 302", result.content());
        assertEquals(0, redirectTargetHits.get());
    }

    @Test
    void nonSuccessStatusDoesNotLeakUpstreamBody() {
        HttpReadOnlyTool tool = new HttpReadOnlyTool(config(
            "/missing", Map.of("type", "object"), Map.of(), Map.of(), 2_000));

        ToolResult result = tool.invoke(invocation("lookup_customer", Map.of()));

        assertFalse(result.success());
        assertEquals("HTTP tool returned status 404", result.content());
        assertFalse(result.content().contains("sensitive"));
    }

    @Test
    void oversizedResponsesAreRejectedBeforeTheyReachTheModel() {
        HttpReadOnlyTool tool = new HttpReadOnlyTool(config(
            "/large", Map.of("type", "object"), Map.of(), Map.of(), 64));

        ToolResult result = tool.invoke(invocation("lookup_customer", Map.of()));

        assertFalse(result.success());
        assertTrue(result.content().contains("size limit"));
        assertFalse(result.content().contains("xxxx"));
    }

    @Test
    void requestTimeoutReturnsASafeError() {
        HttpReadOnlyTool tool = new HttpReadOnlyTool(config(
            "/slow", Map.of("type", "object"), Map.of(), Map.of(), 2_000,
            Duration.ofSeconds(1), Duration.ofMillis(50)));

        ToolResult result = tool.invoke(invocation("lookup_customer", Map.of()));

        assertFalse(result.success());
        assertEquals("HTTP tool request timed out", result.content());
    }

    @Test
    void providerOnlyExposesToolsWithinExplicitScope() {
        HttpReadOnlyToolConfig config = config(
            "/customers/{customerId}", customerSchema(), Map.of(), Map.of(), 2_000);
        HttpReadOnlyToolProvider provider = new HttpReadOnlyToolProvider(List.of(config));

        assertEquals(1, provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-1")).size());
        assertTrue(provider.toolsFor(request("tenant-b", "workspace-1", "alice", "agent-1")).isEmpty());
        assertTrue(provider.toolsFor(request("tenant-a", "workspace-2", "alice", "agent-1")).isEmpty());
        assertTrue(provider.toolsFor(request("tenant-a", "workspace-1", "bob", "agent-1")).isEmpty());
        assertTrue(provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-2")).isEmpty());
        assertFalse(provider.getClass().getSimpleName().isEmpty());
    }

    @Test
    void providerRequiresAnAllowedRoleFromTheRunSnapshotWhenConfigured() {
        HttpReadOnlyToolConfig base = config(
            "/customers/{customerId}", customerSchema(), Map.of(), Map.of(), 2_000);
        HttpReadOnlyToolConfig roleScoped = new HttpReadOnlyToolConfig(
            base.name(), base.description(), base.baseUri(), base.pathTemplate(),
            base.inputSchema(), base.queryParameters(), base.headers(), base.credentialHeader(),
            base.allowedTenants(), base.allowedWorkspaces(), base.allowedAgents(), base.allowedUsers(),
            base.connectTimeout(), base.requestTimeout(), base.maxResponseBytes(),
            Set.of("finance"));
        HttpReadOnlyToolProvider provider = new HttpReadOnlyToolProvider(List.of(roleScoped));

        assertEquals(1, provider.toolsFor(requestWithRoles(Set.of("finance", "approver"))).size());
        assertTrue(provider.toolsFor(requestWithRoles(Set.of("ops"))).isEmpty());
        assertTrue(provider.toolsFor(requestWithRoles(Set.of())).isEmpty());
    }

    @Test
    void duplicateToolNamesFailBeforeAnyRequest() {
        HttpReadOnlyToolConfig first = config(
            "/customers/{customerId}", customerSchema(), Map.of(), Map.of(), 2_000);
        HttpReadOnlyToolConfig second = new HttpReadOnlyToolConfig(
            "LOOKUP_CUSTOMER", first.description(), first.baseUri(), first.pathTemplate(),
            first.inputSchema(), first.queryParameters(), first.headers(),
            first.allowedTenants(), first.allowedWorkspaces(), first.allowedAgents(),
            first.allowedUsers(), first.connectTimeout(), first.requestTimeout(), 2_000);

        assertThrows(IllegalArgumentException.class,
            () -> new HttpReadOnlyToolProvider(List.of(first, second)));
        assertEquals(0, requests.get());
    }

    @Test
    void configMustDeclareATenantScope() {
        assertThrows(IllegalArgumentException.class,
            () -> new HttpReadOnlyToolConfig(
                "lookup_customer", "Read-only lookup", URI.create("http://127.0.0.1:" + port),
                "/customers/{customerId}", customerSchema(), Map.of(), Map.of(),
                Set.of(), Set.of(), Set.of(), Set.of(),
                Duration.ofSeconds(1), Duration.ofSeconds(1), 2_000));
    }

    private HttpReadOnlyToolConfig config(
        String path,
        Map<String, Object> schema,
        Map<String, String> query,
        Map<String, String> headers,
        int maxResponseBytes
    ) {
        return config(path, schema, query, headers, maxResponseBytes,
            Duration.ofSeconds(2), Duration.ofSeconds(2));
    }

    private HttpReadOnlyToolConfig config(
        String path,
        Map<String, Object> schema,
        Map<String, String> query,
        Map<String, String> headers,
        int maxResponseBytes,
        Duration connectTimeout,
        Duration requestTimeout
    ) {
        return new HttpReadOnlyToolConfig(
            "lookup_customer",
            "Read-only customer lookup. Returns a JSON object.",
            URI.create("http://127.0.0.1:" + port),
            path,
            schema,
            query,
            headers,
            Set.of("tenant-a"),
            Set.of("workspace-1"),
            Set.of("agent-1"),
            Set.of("alice"),
            connectTimeout,
            requestTimeout,
            maxResponseBytes
        );
    }

    private static Map<String, Object> customerSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("customerId", Map.of("type", "string"));
        properties.put("status", Map.of("type", "string"));
        properties.put("limit", Map.of("type", "integer"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("customerId"));
        return schema;
    }

    private static ToolInvocation invocation(String toolName, Map<String, Object> arguments) {
        return new ToolInvocation(
            "call_test", toolName, arguments,
            new ToolInvocationContext(
                "run_test", "sess_test", "tenant-a", "workspace-1", "alice", "agent-1"));
    }

    private static RuntimeRequest request(
        String tenantId,
        String workspaceId,
        String user,
        String agentId
    ) {
        return new RuntimeRequest(
            "run_scope", "sess_scope", tenantId, workspaceId, user, agentId, "hello", Map.of());
    }

    private static RuntimeRequest requestWithRoles(Set<String> roles) {
        return new RuntimeRequest(
            "run_scope", "sess_scope", "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", Map.of(), List.of(), roles);
    }

    private void record(HttpExchange exchange) {
        requests.incrementAndGet();
        captured.add(new CapturedRequest(
            exchange.getRequestURI().getRawPath(),
            exchange.getRequestURI().getRawQuery(),
            exchange.getRequestHeaders().getFirst("Authorization"),
            exchange.getRequestHeaders().getFirst("X-Trace-Source")
        ));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (java.io.OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static String decodeQueryValue(String rawQuery, String name) {
        for (String pair : rawQuery.split("&")) {
            String[] parts = pair.split("=", 2);
            if (URLDecoder.decode(parts[0], StandardCharsets.UTF_8).equals(name)) {
                return URLDecoder.decode(parts.length == 2 ? parts[1] : "", StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private record CapturedRequest(
        String rawPath,
        String rawQuery,
        String authorization,
        String traceSource
    ) {
    }
}
