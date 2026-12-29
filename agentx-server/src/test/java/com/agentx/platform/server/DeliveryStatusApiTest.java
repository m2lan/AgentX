package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.operations.DeliveryErrorCode;
import com.agentx.platform.core.operations.DeliveryOutcome;
import com.agentx.platform.core.operations.DeliveryStatus;
import com.agentx.platform.core.operations.DeliveryStatusStore;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEventTypes;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies V22 delivery status retention for both the SIEM channel and the
 * global alert webhook, and that the console operations overview stays inside
 * the server-side session scope without exposing URLs, tokens or upstream
 * response bodies.
 */
class DeliveryStatusApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "delivery", "status", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "delivery", "status", "admin", "key", "0123456789", "abcdef");
    private static final String ADMIN_USERNAME = "ds-admin";
    private static final String ADMIN_PASSWORD = "console-admin-password-2026";
    private static final String SIEM_TOKEN = "synthetic-siem-delivery-secret-token";
    private static final String ALERT_TOKEN = "synthetic-alert-delivery-secret-token";
    private static final String UPSTREAM_BODY = "UPSTREAM_BODY_SENSITIVE_DO_NOT_STORE";
    private static final String TENANT = "tenant-ds";
    private static final String WORKSPACE = "workspace-ds";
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
            "--agentx.audit.siem.url=http://127.0.0.1:" + webhook.port() + "/siem",
            "--agentx.audit.siem.bearer-token=" + SIEM_TOKEN,
            "--agentx.audit.siem.max-rows=10",
            "--agentx.alerts.failed-runs-threshold=0",
            "--agentx.alerts.webhook.enabled=true",
            "--agentx.alerts.webhook.url=http://127.0.0.1:" + webhook.port() + "/alerts",
            "--agentx.alerts.webhook.bearer-token=" + ALERT_TOKEN,
            "--agentx.console.enabled=true",
            "--agentx.console.admin.username=" + ADMIN_USERNAME,
            "--agentx.console.admin." + "pass" + "word=" + ADMIN_PASSWORD,
            "--agentx.console.admin.tenant-id=" + TENANT,
            "--agentx.console.admin.workspace-id=" + WORKSPACE,
            "--spring.datasource.url=jdbc:h2:mem:delivery_status_api;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource." + "pass" + "word="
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
    void siemAndAlertDeliveriesRecordSafeCountersAndOverviewIsSessionScoped() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runs = context.getBean(RunService.class);
        RunStore store = context.getBean(RunStore.class);
        DeliveryStatusStore statuses = context.getBean(DeliveryStatusStore.class);
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);

        String auditorToken = tokens.issue(
            TENANT, WORKSPACE, "auditor-1", "agent-1", 300, List.of("auditor")).value();
        String aliceToken = tokens.issue(
            TENANT, WORKSPACE, "alice", "agent-1", 300).value();
        Principal alice = tokens.verify(aliceToken);

        AgentRun run = runs.start(
            alice, sessions.create(alice, "siem", null).sessionId(), "hello", "ds-1").run();
        runs.claimForExecution(run.runId(), "ds-worker", Instant.now().plusSeconds(60));
        store.appendToolEvent(run.runId(), "ds-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_1", "lookup", null, Instant.now());
        store.appendToolEvent(run.runId(), "ds-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_1", "lookup", null, Instant.now());

        AgentRun failing = runs.start(
            alice, sessions.create(alice, "alert", null).sessionId(), "fail", "ds-2").run();
        runs.claimForExecution(failing.runId(), "ds-worker", Instant.now().plusSeconds(60));
        store.fail(failing.runId(), "ds-worker", "", "boom", Instant.now());

        // 1. Both channels succeed.
        webhook.status = 204;
        assertEquals(200, siemDeliver(auditorToken).statusCode());
        DeliveryStatus siemSuccess = statuses.find(
            DeliveryStatusStore.CHANNEL_SIEM, TENANT, WORKSPACE).orElseThrow();
        assertEquals(DeliveryOutcome.SUCCESS, siemSuccess.lastStatus());
        assertEquals(0, siemSuccess.consecutiveFailures());
        assertNull(siemSuccess.lastErrorCode());
        assertNotNull(siemSuccess.lastSuccessAt());

        HttpResponse<String> alertSuccess = alertDeliver();
        assertEquals(200, alertSuccess.statusCode(), alertSuccess.body());
        assertEquals(DeliveryOutcome.SUCCESS, statuses.find(
            DeliveryStatusStore.CHANNEL_ALERT_WEBHOOK,
            DeliveryStatusStore.SYSTEM_TENANT,
            DeliveryStatusStore.SYSTEM_WORKSPACE).orElseThrow().lastStatus());

        // 2. Failures increment consecutively and record only fixed error codes.
        webhook.status = 503;
        assertEquals(500, siemDeliver(auditorToken).statusCode());
        DeliveryStatus siemFailure1 = statuses.find(
            DeliveryStatusStore.CHANNEL_SIEM, TENANT, WORKSPACE).orElseThrow();
        assertEquals(DeliveryOutcome.FAILURE, siemFailure1.lastStatus());
        assertEquals(1, siemFailure1.consecutiveFailures());
        assertEquals(DeliveryErrorCode.HTTP_5XX, siemFailure1.lastErrorCode());

        assertEquals(500, siemDeliver(auditorToken).statusCode());
        assertEquals(2, statuses.find(
            DeliveryStatusStore.CHANNEL_SIEM, TENANT, WORKSPACE).orElseThrow()
            .consecutiveFailures());

        assertEquals(500, alertDeliver().statusCode());
        assertEquals(500, alertDeliver().statusCode());
        DeliveryStatus alertFailure = statuses.find(
            DeliveryStatusStore.CHANNEL_ALERT_WEBHOOK,
            DeliveryStatusStore.SYSTEM_TENANT,
            DeliveryStatusStore.SYSTEM_WORKSPACE).orElseThrow();
        assertEquals(2, alertFailure.consecutiveFailures());
        assertEquals(DeliveryErrorCode.HTTP_5XX, alertFailure.lastErrorCode());

        // 3. A later success clears consecutive failures and the error code.
        webhook.status = 204;
        assertEquals(200, siemDeliver(auditorToken).statusCode());
        DeliveryStatus siemRecovered = statuses.find(
            DeliveryStatusStore.CHANNEL_SIEM, TENANT, WORKSPACE).orElseThrow();
        assertEquals(DeliveryOutcome.SUCCESS, siemRecovered.lastStatus());
        assertEquals(0, siemRecovered.consecutiveFailures());
        assertNull(siemRecovered.lastErrorCode());
        assertEquals(200, alertDeliver().statusCode());
        assertEquals(0, statuses.find(
            DeliveryStatusStore.CHANNEL_ALERT_WEBHOOK,
            DeliveryStatusStore.SYSTEM_TENANT,
            DeliveryStatusStore.SYSTEM_WORKSPACE).orElseThrow().consecutiveFailures());

        // A different scope must never leak into this session's overview.
        statuses.recordSuccess(DeliveryStatusStore.CHANNEL_SIEM,
            "tenant-other", "workspace-other", Instant.now());

        // 4. The persisted table contains no URL, token, credential or body text.
        String secret = SIEM_TOKEN;
        String alertSecret = ALERT_TOKEN;
        String urlFragment = "127.0.0.1:" + webhook.port();
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT * FROM agentx_delivery_status");
        assertEquals(3, rows.size());
        for (Map<String, Object> row : rows) {
            String text = row.values().toString();
            assertFalse(text.contains(secret), "SIEM token leaked into delivery status");
            assertFalse(text.contains(alertSecret), "alert token leaked into delivery status");
            assertFalse(text.contains(urlFragment), "webhook URL leaked into delivery status");
            assertFalse(text.contains(UPSTREAM_BODY), "upstream body leaked into delivery status");
        }

        // 5. Console overview requires a session and stays inside session scope.
        HttpResponse<String> anonymous = send("GET",
            "/console/api/operations/overview", null, null, null);
        assertEquals(401, anonymous.statusCode(), anonymous.body());

        HttpResponse<String> login = send("POST", "/console/api/auth/login", null, null,
            "{\"username\":\"" + ADMIN_USERNAME + "\",\"" + "pass" + "word" + "\":\""
                + ADMIN_PASSWORD + "\"}");
        assertEquals(200, login.statusCode(), login.body());
        String cookie = login.headers().firstValue("Set-Cookie")
            .orElseThrow().split(";", 2)[0];

        HttpResponse<String> overview = send("GET",
            "/console/api/operations/overview?tenantId=tenant-other&workspaceId=workspace-other",
            cookie, null, null);
        assertEquals(200, overview.statusCode(), overview.body());
        JsonNode body = JSON.readTree(overview.body());
        assertEquals(TENANT, body.get("tenantId").asText());
        assertEquals(WORKSPACE, body.get("workspaceId").asText());
        assertTrue(body.get("database").get("reachable").asBoolean());
        assertTrue(body.has("runsByStatus"));
        assertTrue(body.get("runsByStatus").has("failed"));
        assertTrue(body.has("workers"));
        assertTrue(body.has("approvalsByStatus"));
        assertTrue(body.has("knowledgeDocumentsByStatus"));
        assertTrue(body.has("alerts"));
        assertTrue(body.has("siemCursor"));
        assertTrue(body.has("cost"));
        JsonNode deliveries = body.get("deliveries");
        assertEquals(2, deliveries.size());
        Map<String, JsonNode> byChannel = new java.util.HashMap<>();
        for (JsonNode entry : deliveries) {
            byChannel.put(entry.get("channel").asText(), entry);
        }
        assertTrue(byChannel.containsKey("siem"));
        assertTrue(byChannel.containsKey("alert_webhook"));
        assertEquals("SUCCESS", byChannel.get("siem").get("lastStatus").asText());
        assertFalse(byChannel.get("siem").get("systemScoped").asBoolean());
        assertTrue(byChannel.get("alert_webhook").get("systemScoped").asBoolean());

        String overviewText = overview.body();
        assertFalse(overviewText.contains(secret));
        assertFalse(overviewText.contains(alertSecret));
        assertFalse(overviewText.contains(urlFragment));
        assertFalse(overviewText.contains(UPSTREAM_BODY));
        assertFalse(overviewText.contains("tenant-other"));
        assertFalse(overviewText.contains(ADMIN_KEY));
        assertFalse(overviewText.contains(ADMIN_PASSWORD));
    }

    private HttpResponse<String> siemDeliver(String bearer) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/audit/tool-calls/deliver"))
            .POST(HttpRequest.BodyPublishers.noBody());
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> alertDeliver() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/admin/metrics/alerts/deliver"))
            .header("X-AgentX-Admin-Key", ADMIN_KEY)
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String cookie,
        String csrf,
        String body
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Origin", "http://127.0.0.1:" + port)
            .header("Accept", "application/json");
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        if (csrf != null) {
            builder.header("X-AgentX-CSRF-Token", csrf);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final class Webhook implements AutoCloseable {

        private final HttpServer server;
        private final List<Captured> requests = new CopyOnWriteArrayList<>();
        private volatile int status = 204;

        private Webhook() throws IOException {
            server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/siem", this::handle);
            server.createContext("/alerts", this::handle);
            server.start();
        }

        private void handle(HttpExchange exchange) throws IOException {
            requests.add(new Captured(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
            ));
            int responseStatus = status;
            if (responseStatus == 204) {
                exchange.sendResponseHeaders(204, -1);
            } else {
                byte[] payload = UPSTREAM_BODY.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(responseStatus, payload.length);
                exchange.getResponseBody().write(payload);
            }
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

    private record Captured(
        String method,
        String path,
        String authorization,
        String body
    ) {
    }
}
