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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpWriteToolTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger redirectTargetHits = new AtomicInteger();
    private final AtomicReference<String> lastMethod = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastQuery = new AtomicReference<>();
    private final AtomicReference<String> lastIdempotency = new AtomicReference<>();
    private final AtomicReference<String> lastAuth = new AtomicReference<>();
    private final AtomicReference<String> lastContentType = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private JsonMapper json;

    @BeforeEach
    void startServer() throws IOException {
        json = JsonMapper.builder().build();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            lastMethod.set(exchange.getRequestMethod());
            lastPath.set(exchange.getRequestURI().getRawPath());
            lastQuery.set(exchange.getRequestURI().getRawQuery());
            lastIdempotency.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/api/redirect")) {
                exchange.getResponseHeaders().add("Location", "/secret-target");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            }
            if (path.startsWith("/api/secret-target")) {
                redirectTargetHits.incrementAndGet();
                respond(exchange, 200, "ok");
                return;
            }
            if (path.startsWith("/api/fail")) {
                respond(exchange, 500, "upstream secret db_password={{SECRET_3cu3yklv}}");
                return;
            }
            respond(exchange, 200, "{\"id\":\"ord_1\",\"created\":true}");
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
    void postSendsFixedEndpointOnlyMappedBodyAndPlatformIdempotencyHeader() throws Exception {
        HttpWriteToolConfig config = config(
            "POST", "/api/orders/{orderId}/notes", schema(),
            Map.of("verbose", "verbose"),
            Map.of("note_text", "text", "note_meta", "meta"),
            Map.of("Authorization", "Bearer synthetic-write-token"),
            Set.of("tenant-a"));
        HttpWriteTool tool = new HttpWriteTool(config);

        ToolInvocation invocation = new ToolInvocation(
            "call_1", "create_order_note",
            Map.of(
                "orderId", "42",
                "text", "hello world",
                "meta", Map.of("tag", "vip"),
                "verbose", true,
                "unmappedField", "must-not-leak"),
            context(),
            "apr_0123456789abcdef");

        ToolResult result = tool.invoke(invocation);

        assertTrue(result.success(), result.content());
        assertEquals("POST", lastMethod.get());
        assertEquals("/api/orders/42/notes", lastPath.get());
        assertEquals("verbose=true", lastQuery.get());
        assertEquals("apr_0123456789abcdef", lastIdempotency.get());
        assertEquals("Bearer synthetic-write-token", lastAuth.get());
        assertTrue(lastContentType.get().startsWith("application/json"));

        JsonNode body = json.readTree(lastBody.get());
        assertEquals("hello world", body.get("note_text").asString());
        assertEquals("vip", body.get("note_meta").get("tag").asString());
        assertEquals(2, body.size(), "only mapped body fields may be sent: " + lastBody.get());
        assertFalse(lastBody.get().contains("unmappedField"));
        assertFalse(lastBody.get().contains("must-not-leak"));
    }

    @Test
    void pathTraversalAndUnknownArgumentsAreRejectedBeforeSending() {
        HttpWriteTool tool = new HttpWriteTool(config(
            "POST", "/api/orders/{orderId}/notes", schema(),
            Map.of(), Map.of("note_text", "text"), Map.of(), Set.of("tenant-a")));

        ToolResult traversal = tool.invoke(new ToolInvocation(
            "c1", "create_order_note",
            Map.of("orderId", "..", "text", "x"), context(), null));
        assertFalse(traversal.success());
        assertEquals("Invalid path argument: orderId", traversal.content());

        ToolResult unknown = tool.invoke(new ToolInvocation(
            "c2", "create_order_note",
            Map.of("orderId", "42", "text", "x", "method", "GET"), context(), null));
        assertFalse(unknown.success());
        assertEquals("Unknown tool argument", unknown.content());
        assertEquals(0, requests.get());
    }

    @Test
    void nonTwoXxStatusAndRedirectDoNotLeakBodiesOrFollowLocation() {
        HttpWriteTool failTool = new HttpWriteTool(config(
            "PATCH", "/api/fail", schema(), Map.of(), Map.of("note_text", "text"),
            Map.of(), Set.of("tenant-a")));
        ToolResult failure = failTool.invoke(invocation(Map.of("orderId", "42", "text", "secret")));
        assertFalse(failure.success());
        assertEquals("HTTP tool returned status 500", failure.content());
        assertFalse(failure.content().contains("password"));

        HttpWriteTool redirectTool = new HttpWriteTool(config(
            "PUT", "/api/redirect", schema(), Map.of(), Map.of("note_text", "text"),
            Map.of(), Set.of("tenant-a")));
        ToolResult redirect = redirectTool.invoke(invocation(Map.of("orderId", "42", "text", "x")));
        assertEquals("HTTP tool returned status 302", redirect.content());
        assertEquals(0, redirectTargetHits.get());
    }

    @Test
    void directThreadInterruptionAbortsBlockingWriteRequest() throws Exception {
        HttpWriteTool slowTool = new HttpWriteTool(new HttpWriteToolConfig(
            "create_order_note", "Create note", "POST",
            URI.create("http://127.0.0.1:" + port), "/api/slow_write", schema(),
            Map.of(), Map.of("note_text", "text"), Map.of(), "Idempotency-Key",
            Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(2), Duration.ofSeconds(10), 65536));
        CountDownLatch received = new CountDownLatch(1);
        server.createContext("/api/slow_write", exchange -> {
            received.countDown();
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                respond(exchange, 200, "{\"ok\":true}");
            } catch (Exception ignored) {
            }
        });

        AtomicReference<ToolResult> outcome = new AtomicReference<>();
        Thread worker = new Thread(() -> outcome.set(slowTool.invoke(
            invocation(Map.of("orderId", "42", "text", "x")))));
        worker.start();
        assertTrue(received.await(2, TimeUnit.SECONDS));
        Thread.sleep(50);

        worker.interrupt();
        worker.join(2_000);

        assertFalse(worker.isAlive(), "interrupted HTTP write must return promptly");
        assertFalse(outcome.get().success());
        assertEquals("Tool request was interrupted", outcome.get().content());
    }

    @Test
    void fallbackIdempotencyKeyIsDeterministicAndHeaderSafe() {
        HttpWriteTool tool = new HttpWriteTool(config(
            "POST", "/api/orders/{orderId}/notes", schema(),
            Map.of(), Map.of("note_text", "text"), Map.of(), Set.of("tenant-a")));

        tool.invoke(new ToolInvocation(
            "call:1/\r\nInjected", "create_order_note",
            Map.of("orderId", "42", "text", "x"), context(), null));
        String first = lastIdempotency.get();
        assertTrue(first.matches("axw-[0-9a-f]{64}"), first);

        tool.invoke(new ToolInvocation(
            "call:1/\r\nInjected", "create_order_note",
            Map.of("orderId", "42", "text", "x"), context(), null));
        assertEquals(first, lastIdempotency.get());
    }

    @Test
    void configRejectsUnsafeWriteShapesAndHidesHeadersInToString() {
        assertThrows(IllegalArgumentException.class, () -> new HttpWriteToolConfig(
            "t", "d", "GET", URI.create("http://127.0.0.1:1"), "/x", schema(),
            Map.of(), Map.of(), Map.of(), null, Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(1), Duration.ofSeconds(1), 1024));
        assertThrows(IllegalArgumentException.class, () -> new HttpWriteToolConfig(
            "t", "d", "POST", URI.create("http://127.0.0.1:1"), "/x", schema(),
            Map.of(), Map.of(), Map.of(), null, Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(1), Duration.ofSeconds(1), 1024));
        assertThrows(IllegalArgumentException.class, () -> new HttpWriteToolConfig(
            "t", "d", "DELETE", URI.create("http://127.0.0.1:1"), "/x", schema(),
            Map.of(), Map.of("note_text", "text"), Map.of(), null,
            Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(1), Duration.ofSeconds(1), 1024));
        assertThrows(IllegalArgumentException.class, () -> new HttpWriteToolConfig(
            "t", "d", "POST", URI.create("http://127.0.0.1:1"), "/x", schema(),
            Map.of(), Map.of("note_text", "text"), Map.of("Idempotency-Key", "static"),
            null, Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(1), Duration.ofSeconds(1), 1024));
        assertThrows(IllegalArgumentException.class, () -> new HttpWriteTool(
            new HttpWriteToolConfig(
                "t", "d", "POST", URI.create("http://127.0.0.1:1"), "/x", schema(),
                Map.of(), Map.of("body_field", "missing_prop"), Map.of(), null,
                Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
                Duration.ofSeconds(1), Duration.ofSeconds(1), 1024)));
        assertThrows(IllegalArgumentException.class, () -> new HttpWriteToolConfig(
            "t", "d", "POST", URI.create("http://127.0.0.1:1"), "/x", schema(),
            Map.of(), Map.of("note_text", "text"), Map.of("Content-Type", "text/plain"),
            null, Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(1), Duration.ofSeconds(1), 1024));

        HttpWriteToolConfig valid = config(
            "POST", "/api/notes", schema(), Map.of(), Map.of("note_text", "text"),
            Map.of("Authorization", "Bearer do-not-print-me"), Set.of("tenant-a"));
        assertFalse(valid.toString().contains("do-not-print-me"));
    }

    @Test
    void providerFiltersByExplicitScopeAndRejectsDuplicateNames() {
        HttpWriteToolConfig config = config(
            "DELETE", "/api/orders/{orderId}/notes", schema(),
            Map.of(), Map.of(), Map.of(), Set.of("tenant-a"));
        HttpWriteToolProvider provider = new HttpWriteToolProvider(List.of(config));

        assertEquals(1, provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-1")).size());
        assertTrue(provider.toolsFor(request("tenant-b", "workspace-1", "alice", "agent-1")).isEmpty());

        assertThrows(IllegalArgumentException.class, () -> new HttpWriteToolProvider(List.of(config, config)));

        HttpWriteTool deleteTool = new HttpWriteTool(config);
        ToolResult result = deleteTool.invoke(invocation(Map.of("orderId", "42", "text", "ignored")));
        assertTrue(result.success(), result.content());
        assertEquals("DELETE", lastMethod.get());
        assertEquals("", lastBody.get());
    }

    @Test
    void providerRequiresAnAllowedRoleFromTheRunSnapshotWhenConfigured() {
        HttpWriteToolConfig base = config(
            "DELETE", "/api/orders/{orderId}/notes", schema(),
            Map.of(), Map.of(), Map.of(), Set.of("tenant-a"));
        HttpWriteToolConfig roleScoped = new HttpWriteToolConfig(
            base.name(), base.description(), base.method(), base.baseUri(), base.pathTemplate(),
            base.inputSchema(), base.queryParameters(), base.bodyParameters(), base.headers(),
            base.idempotencyHeader(), base.credentialHeader(), base.allowedTenants(),
            base.allowedWorkspaces(), base.allowedAgents(), base.allowedUsers(),
            base.connectTimeout(), base.requestTimeout(), base.maxResponseBytes(),
            Set.of("finance"));
        HttpWriteToolProvider provider = new HttpWriteToolProvider(List.of(roleScoped));

        assertEquals(1, provider.toolsFor(requestWithRoles(Set.of("finance", "approver"))).size());
        assertTrue(provider.toolsFor(requestWithRoles(Set.of("ops"))).isEmpty());
        assertTrue(provider.toolsFor(requestWithRoles(Set.of())).isEmpty());
    }

    private HttpWriteToolConfig config(
        String method,
        String path,
        Map<String, Object> schema,
        Map<String, String> query,
        Map<String, String> body,
        Map<String, String> headers,
        Set<String> tenants
    ) {
        return new HttpWriteToolConfig(
            "create_order_note", "Write a note", method,
            URI.create("http://127.0.0.1:" + port), path, schema,
            query, body, headers, "Idempotency-Key", tenants,
            Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(2), Duration.ofSeconds(2), 65536);
    }

    private static Map<String, Object> schema() {
        return Map.of(
            "type", "object",
            "properties", Map.of(
                "orderId", Map.of("type", "string"),
                "text", Map.of("type", "string"),
                "verbose", Map.of("type", "boolean"),
                "meta", Map.of("type", "object"),
                "unmappedField", Map.of("type", "string")
            ),
            "required", List.of("orderId", "text")
        );
    }

    private static ToolInvocation invocation(Map<String, Object> args) {
        return new ToolInvocation("call_1", "create_order_note", args, context(), "apr_test123");
    }

    private static ToolInvocationContext context() {
        return new ToolInvocationContext(
            "run_w1", "sess_w1", "tenant-a", "workspace-1", "alice", "agent-1");
    }

    private static RuntimeRequest request(String tenant, String ws, String user, String agent) {
        return new RuntimeRequest("run_w1", "sess_w1", tenant, ws, user, agent, "hi", Map.of());
    }

    private static RuntimeRequest requestWithRoles(Set<String> roles) {
        return new RuntimeRequest(
            "run_w1", "sess_w1", "tenant-a", "workspace-1", "alice", "agent-1",
            "hi", Map.of(), List.of(), roles);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
