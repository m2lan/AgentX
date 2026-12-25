package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEventTypes;
import com.agentx.platform.server.web.AuditController;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditSiemApiTest {

    private static final String SIGNING_SECRET =
        "audit-siem-api-signing-secret-0123456789abcdef0123456789";
    private static final String ADMIN_KEY =
        "audit-siem-api-admin-key-0123456789abcdef0123456789";
    private static final String SIEM_TOKEN =
        "synthetic-siem-api-bearer-token";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static Webhook webhook;
    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startPlatform() throws Exception {
        webhook = new Webhook();
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=false",
            "--agentx.audit.siem.enabled=true",
            "--agentx.audit.siem.url=http://127.0.0.1:" + webhook.port() + "/hook",
            "--agentx.audit.siem.bearer-token=" + SIEM_TOKEN,
            "--agentx.audit.siem.max-rows=1",
            "--spring.datasource.url=jdbc:h2:mem:audit_siem_api;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        );
        port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
        if (webhook != null) {
            webhook.close();
        }
    }

    @Test
    void auditorPushesBoundedAuditPagesToTheConfiguredWebhookUsingTheExistingCursor() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runs = context.getBean(RunService.class);
        RunStore store = context.getBean(RunStore.class);
        String tenant = "tenant-siem-api";
        String aliceToken = tokens.issue(tenant, "workspace-1", "alice", "agent-1", 120).value();
        String auditorToken = tokens.issue(
            tenant, "workspace-1", "auditor-1", "agent-1", 120,
            List.of("auditor")).value();
        Principal alice = tokens.verify(aliceToken);
        AgentRun run = runs.start(
            alice, sessions.create(alice, "siem", null).sessionId(), "hello", "siem-1").run();
        runs.claimForExecution(run.runId(), "siem-worker", Instant.now().plusSeconds(60));
        store.appendToolEvent(run.runId(), "siem-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_1", "lookup_customer", null, Instant.now());
        store.appendToolEvent(run.runId(), "siem-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_1", "lookup_customer", null,
            Instant.now().plusSeconds(1));

        HttpResponse<String> first = deliver(auditorToken, null);
        assertEquals(200, first.statusCode(), first.body());
        JsonNode body = JSON.readTree(first.body());
        assertTrue(body.get("delivered").asBoolean());
        assertEquals(1, body.get("rows").asInt());
        String nextCursor = first.headers()
            .firstValue(AuditController.NEXT_CURSOR_HEADER).orElse(null);
        assertNotNull(nextCursor);
        assertEquals(1, webhook.requests.size());
        Captured delivered = webhook.requests.get(0);
        assertEquals("POST", delivered.method());
        assertEquals("/hook", delivered.path());
        assertEquals("Bearer " + SIEM_TOKEN, delivered.authorization());
        assertEquals("application/x-ndjson", delivered.contentType());
        assertTrue(delivered.body().contains(run.runId()));
        assertTrue(delivered.body().contains("lookup_customer"));
        assertFalse(delivered.body().contains("arguments"));

        HttpResponse<String> second = deliver(auditorToken,
            "?cursor=" + URLEncoder.encode(nextCursor, StandardCharsets.UTF_8));
        assertEquals(200, second.statusCode(), second.body());
        assertEquals(1, JSON.readTree(second.body()).get("rows").asInt());
        assertTrue(second.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).isEmpty());
        assertEquals(2, webhook.requests.size());

        HttpResponse<String> forbidden = deliver(aliceToken, null);
        assertEquals(403, forbidden.statusCode(), forbidden.body());
        assertEquals(2, webhook.requests.size(), "an unauthorized call must not reach the webhook");
        HttpResponse<String> unauthenticated = deliver(null, null);
        assertEquals(401, unauthenticated.statusCode(), unauthenticated.body());
    }

    private HttpResponse<String> deliver(String bearer, String query) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/audit/tool-calls/deliver"
                    + (query == null ? "" : query)))
            .POST(HttpRequest.BodyPublishers.noBody());
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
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

        private Webhook() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/hook", this::handle);
            server.start();
        }

        private void handle(HttpExchange exchange) throws IOException {
            requests.add(new Captured(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
            ));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        }

        private int port() {
            return server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
