package com.agentx.platform.server.audit;

import com.agentx.platform.core.audit.AuditStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditSiemDeliveryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T06:00:00Z");
    private static final Principal AUDITOR = new Principal(
        "tenant-a", "workspace-1", "auditor-1", "agent-1", "embed",
        NOW.plusSeconds(600), Set.of("auditor"));
    private static final Principal ALICE = new Principal(
        "tenant-a", "workspace-1", "alice", "agent-1", "embed",
        NOW.plusSeconds(600), Set.of());
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void deliversOnlyScopedAuditMetadataWithConfiguredBearerToken() throws Exception {
        List<ToolCallAudit> rows = List.of(
            new ToolCallAudit("run_1", "alice", "call_1", "lookup_customer",
                "tool.call.started", 2, NOW),
            new ToolCallAudit("run_1", "alice", "call_1", "lookup_customer",
                "tool.call.completed", 3, NOW.plusSeconds(1))
        );
        AtomicReference<String> capturedTenant = new AtomicReference<>();
        AtomicReference<String> capturedWorkspace = new AtomicReference<>();
        AtomicReference<String> capturedAgent = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        AuditStore store = (tenantId, workspaceId, agentId, filter, after, limit) -> {
            capturedTenant.set(tenantId);
            capturedWorkspace.set(workspaceId);
            capturedAgent.set(agentId);
            calls.incrementAndGet();
            return rows.subList(0, Math.min(rows.size(), limit));
        };

        try (Webhook webhook = new Webhook()) {
            AuditSiemDeliveryService service = new AuditSiemDeliveryService(
                new ToolCallAuditService(store),
                new AuditSiemSettings(webhook.uri("/siem"), "sink-token", Duration.ofSeconds(2), 10),
                JSON
            );
            AuditSiemDeliveryService.DeliveryResult result =
                service.deliver(AUDITOR, new ToolCallAuditQuery(
                    null, null, null, null, null, null, null, null));

            assertEquals(2, result.rows());
            assertNull(result.nextCursor());
            assertEquals("tenant-a", capturedTenant.get());
            assertEquals("workspace-1", capturedWorkspace.get());
            assertEquals("agent-1", capturedAgent.get());
            assertEquals(1, webhook.requests.size());
            Captured request = webhook.requests.get(0);
            assertEquals("POST", request.method());
            assertEquals("/siem", request.path());
            assertEquals("Bearer sink-token", request.authorization());
            assertEquals("application/x-ndjson", request.contentType());
            String[] lines = request.body().split("\n");
            assertEquals(2, lines.length);
            JsonNode first = JSON.readTree(lines[0]);
            assertEquals("lookup_customer", first.get("toolName").asString());
            assertEquals("tool.call.started", first.get("eventType").asString());
            assertFalse(lines[0].contains("arguments"));
            assertFalse(lines[0].contains("result"));
            assertFalse(lines[0].contains("input"));
        }

        assertThrows(PlatformException.class, () ->
            new AuditSiemDeliveryService(new ToolCallAuditService(store),
                new AuditSiemSettings(new java.net.URI("http://127.0.0.1:1/siem"),
                    null, Duration.ofMillis(100), 10), JSON)
                .deliver(ALICE, new ToolCallAuditQuery(null, null, null, null, null, null, null, null)));
    }

    @Test
    void returnsTheExistingCursorAndFailsClosedOnANon2xxWebhook() throws Exception {
        ToolCallAudit first = new ToolCallAudit(
            "run_1", "alice", "call_1", "lookup_customer", "tool.call.started", 2, NOW);
        ToolCallAudit second = new ToolCallAudit(
            "run_1", "alice", "call_1", "lookup_customer", "tool.call.completed", 3, NOW.plusSeconds(1));
        AuditStore store = (tenantId, workspaceId, agentId, filter, after, limit) ->
            List.of(first, second).subList(0, Math.min(2, limit));

        try (Webhook webhook = new Webhook()) {
            AuditSiemDeliveryService service = new AuditSiemDeliveryService(
                new ToolCallAuditService(store),
                new AuditSiemSettings(webhook.uri("/siem"), null, Duration.ofSeconds(2), 1),
                JSON
            );
            AuditSiemDeliveryService.DeliveryResult page1 =
                service.deliver(AUDITOR, new ToolCallAuditQuery(
                    null, null, null, null, null, null, null, null));
            assertEquals(1, page1.rows());
            assertNotNull(page1.nextCursor());
            assertEquals(1, webhook.requests.size());
            assertNull(webhook.requests.get(0).authorization());

            webhook.status.set(503);
            PlatformException failure = assertThrows(PlatformException.class,
                () -> service.deliver(AUDITOR, new ToolCallAuditQuery(
                    null, null, null, null, null, null, null, null)));
            assertEquals(PlatformException.Code.INTERNAL, failure.code());
            assertEquals("Audit SIEM delivery failed", failure.getMessage());
            assertFalse(failure.getMessage().contains("sensitive-upstream-body"));
            assertEquals(2, webhook.requests.size());
        }
    }

    private record Captured(
        String method,
        String path,
        String authorization,
        String contentType,
        String body
    ) {
    }

    private static final class Webhook implements AutoCloseable {

        private final HttpServer server;
        private final List<Captured> requests = new CopyOnWriteArrayList<>();
        private final AtomicInteger status = new AtomicInteger(204);

        private Webhook() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/sink", exchange -> handle(exchange));
            server.createContext("/siem", exchange -> handle(exchange));
            server.start();
        }

        private void handle(HttpExchange exchange) throws IOException {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new Captured(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                body
            ));
            int responseStatus = status.get();
            byte[] response = responseStatus >= 400
                ? "sensitive-upstream-body".getBytes(StandardCharsets.UTF_8)
                : new byte[0];
            exchange.sendResponseHeaders(responseStatus, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        }

        private java.net.URI uri(String path) {
            return java.net.URI.create(
                "http://127.0.0.1:" + server.getAddress().getPort() + path);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
