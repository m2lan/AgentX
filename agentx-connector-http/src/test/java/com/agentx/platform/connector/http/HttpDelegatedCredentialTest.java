package com.agentx.platform.connector.http;

import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpDelegatedCredentialTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> lastMethod = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
    private final AtomicReference<String> lastTrace = new AtomicReference<>();
    private final AtomicReference<String> lastIdempotency = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            lastMethod.set(exchange.getRequestMethod());
            lastPath.set(exchange.getRequestURI().getRawPath());
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastTrace.set(exchange.getRequestHeaders().getFirst("X-Trace-Source"));
            lastIdempotency.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"ok\":true}");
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
    void readToolResolvesCredentialPerCallerAndForwardsOnlyConfiguredHeader() {
        List<ToolInvocationContext> seen = new CopyOnWriteArrayList<>();
        List<String> seenToolNames = new CopyOnWriteArrayList<>();
        DelegatedCredentialProvider provider = (context, toolName) -> {
            seen.add(context);
            seenToolNames.add(toolName);
            return Optional.of(new DelegatedCredential(
                "Bearer " + context.externalUserId() + "-delegated"));
        };
        HttpReadOnlyTool tool = new HttpReadOnlyTool(
            readConfig("Authorization", Map.of("X-Trace-Source", "trace-read")), provider);

        ToolInvocation alice = invocation("alice", "run_alice");
        ToolResult first = tool.invoke(alice);
        assertTrue(first.success(), first.content());
        assertEquals("Bearer alice-delegated", lastAuthorization.get());
        assertEquals("trace-read", lastTrace.get());
        assertEquals(alice.context(), seen.get(0));
        assertEquals("lookup_customer", seenToolNames.get(0));
        assertEquals(1, requests.get());

        ToolInvocation bob = invocation("bob", "run_bob");
        ToolResult second = tool.invoke(bob);
        assertTrue(second.success(), second.content());
        assertEquals("Bearer bob-delegated", lastAuthorization.get());
        assertEquals(bob.context(), seen.get(1));
        assertEquals("lookup_customer", seenToolNames.get(1));
        assertEquals(2, requests.get());
    }

    @Test
    void missingOrFailingDelegatedCredentialNeverContactsUpstreamOrLeaksProviderError() {
        HttpReadOnlyTool missingTool = new HttpReadOnlyTool(
            readConfig("Authorization", Map.of()),
            (context, toolName) -> Optional.empty());

        ToolResult missing = missingTool.invoke(invocation("alice", "run_missing"));
        assertFalse(missing.success());
        assertEquals("No delegated credential available", missing.content());
        assertEquals(0, requests.get());

        HttpReadOnlyTool failingTool = new HttpReadOnlyTool(
            readConfig("Authorization", Map.of()),
            (context, toolName) -> {
                throw new IllegalStateException("provider-secret-token-must-not-leak");
            });
        ToolResult failed = failingTool.invoke(invocation("alice", "run_failing"));
        assertFalse(failed.success());
        assertEquals("No delegated credential available", failed.content());
        assertFalse(failed.content().contains("provider-secret"));
        assertEquals(0, requests.get());

        AtomicInteger calls = new AtomicInteger();
        HttpReadOnlyTool noContextTool = new HttpReadOnlyTool(
            readConfig("Authorization", Map.of()),
            (context, toolName) -> {
                calls.incrementAndGet();
                return Optional.of(new DelegatedCredential("Bearer alice-delegated"));
            });
        ToolResult noContext = noContextTool.invoke(new ToolInvocation(
            "call_no_context", "lookup_customer", Map.of("customerId", "42"), null));
        assertFalse(noContext.success());
        assertEquals("No delegated credential available", noContext.content());
        assertEquals(0, calls.get());
        assertEquals(0, requests.get());
    }

    @Test
    void invalidArgumentsDoNotResolveACredentialOrContactUpstream() {
        AtomicInteger calls = new AtomicInteger();
        HttpReadOnlyTool tool = new HttpReadOnlyTool(
            readConfig("Authorization", Map.of()),
            (context, toolName) -> {
                calls.incrementAndGet();
                return Optional.of(new DelegatedCredential("Bearer alice-delegated"));
            });

        ToolResult result = tool.invoke(invocationWithArguments(
            "alice", "run_invalid", Map.of()));

        assertFalse(result.success());
        assertEquals(0, calls.get());
        assertEquals(0, requests.get());
    }

    @Test
    void delegatedCredentialHeaderMustBeAllowlistedAndDisjointFromOtherHeaders() {
        assertThrows(IllegalArgumentException.class,
            () -> readConfig("Authorization", Map.of("authorization", "Bearer static-not-used")));
        assertThrows(IllegalArgumentException.class,
            () -> readConfig("Host", Map.of()));
        assertThrows(IllegalArgumentException.class,
            () -> readConfig("Content-Type", Map.of()));
        assertThrows(IllegalArgumentException.class,
            () -> readConfig("   ", Map.of()));
        assertThrows(IllegalArgumentException.class,
            () -> new HttpReadOnlyTool(readConfig("Authorization", Map.of())));

        assertThrows(IllegalArgumentException.class,
            () -> writeConfig("Idempotency-Key", Map.of()));
        assertThrows(IllegalArgumentException.class,
            () -> writeConfig("Authorization", Map.of("Authorization", "Bearer static-not-used")));
        assertThrows(IllegalArgumentException.class,
            () -> new HttpWriteTool(writeConfig("Authorization", Map.of())));
    }

    @Test
    void writeToolAddsDelegatedCredentialAlongsideFixedHeadersAndApprovalIdempotencyKey() {
        List<ToolInvocationContext> seen = new ArrayList<>();
        List<String> seenToolNames = new ArrayList<>();
        HttpWriteTool tool = new HttpWriteTool(
            writeConfig("Authorization", Map.of("X-Trace-Source", "trace-write")),
            (context, toolName) -> {
                seen.add(context);
                seenToolNames.add(toolName);
                return Optional.of(new DelegatedCredential(
                    "Bearer " + context.externalUserId() + "-delegated"));
            });
        ToolInvocation invocation = new ToolInvocation(
            "call_write_1", "update_customer",
            Map.of("customerId", "42", "customerName", "Ada"),
            context("alice", "run_write"),
            "apr_synthetic_1");

        ToolResult result = tool.invoke(invocation);

        assertTrue(result.success(), result.content());
        assertEquals(1, seen.size());
        assertEquals("update_customer", seenToolNames.get(0));
        assertEquals("POST", lastMethod.get());
        assertEquals("/customers/42", lastPath.get());
        assertEquals("Bearer alice-delegated", lastAuthorization.get());
        assertEquals("trace-write", lastTrace.get());
        assertEquals("apr_synthetic_1", lastIdempotency.get());
        assertTrue(lastBody.get().contains("Ada"));
        assertEquals(1, requests.get());
    }

    @Test
    void writeToolDoesNotContactUpstreamWithoutADelegatedCredential() {
        HttpWriteTool tool = new HttpWriteTool(
            writeConfig("Authorization", Map.of()),
            (context, toolName) -> Optional.empty());
        ToolInvocation invocation = new ToolInvocation(
            "call_write_2", "update_customer",
            Map.of("customerId", "42", "customerName", "Ada"),
            context("alice", "run_write_missing"),
            "apr_synthetic_2");

        ToolResult result = tool.invoke(invocation);

        assertFalse(result.success());
        assertEquals("No delegated credential available", result.content());
        assertEquals(0, requests.get());
    }

    private HttpReadOnlyToolConfig readConfig(String credentialHeader, Map<String, String> headers) {
        return new HttpReadOnlyToolConfig(
            "lookup_customer",
            "Read-only delegated lookup",
            URI.create("http://127.0.0.1:" + port),
            "/customers/{customerId}",
            schema(false),
            Map.of(),
            headers,
            credentialHeader,
            Set.of("tenant-a"),
            Set.of("workspace-1"),
            Set.of("agent-1"),
            Set.of("alice", "bob"),
            Duration.ofSeconds(2),
            Duration.ofSeconds(2),
            2_000);
    }

    private HttpWriteToolConfig writeConfig(String credentialHeader, Map<String, String> headers) {
        return new HttpWriteToolConfig(
            "update_customer",
            "Delegated write",
            "POST",
            URI.create("http://127.0.0.1:" + port),
            "/customers/{customerId}",
            schema(true),
            Map.of(),
            Map.of("name", "customerName"),
            headers,
            "Idempotency-Key",
            credentialHeader,
            Set.of("tenant-a"),
            Set.of(),
            Set.of(),
            Set.of(),
            Duration.ofSeconds(2),
            Duration.ofSeconds(2),
            2_000);
    }

    private static Map<String, Object> schema(boolean write) {
        Map<String, Object> properties = new java.util.LinkedHashMap<>();
        properties.put("customerId", Map.of("type", "string"));
        if (write) {
            properties.put("customerName", Map.of("type", "string"));
        }
        Map<String, Object> schema = new java.util.LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", write
            ? List.of("customerId", "customerName")
            : List.of("customerId"));
        return schema;
    }

    private static ToolInvocation invocation(String user, String runId) {
        return invocationWithArguments(user, runId, Map.of("customerId", "42"));
    }

    private static ToolInvocation invocationWithArguments(
        String user,
        String runId,
        Map<String, Object> arguments
    ) {
        return new ToolInvocation(
            "call_test", "lookup_customer", arguments, context(user, runId));
    }

    private static ToolInvocationContext context(String user, String runId) {
        return new ToolInvocationContext(
            runId, "sess_" + runId, "tenant-a", "workspace-1", user, "agent-1");
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (java.io.OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
