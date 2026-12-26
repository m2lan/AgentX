package com.agentx.platform.server.observability;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import com.agentx.platform.protocol.AlertDeliveryView;
import com.agentx.platform.server.config.AlertThresholdsProperties;
import com.agentx.platform.server.config.AlertWebhookProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertWebhookDeliveryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-26T08:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void deliversOnlyFiringAlertsWithBearerAndFailsClosedOnNon2xx() throws Exception {
        AtomicInteger status = new AtomicInteger(204);
        List<Captured> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/alerts", exchange -> handle(exchange, requests, status));
        server.start();
        try {
            AlertThresholdsProperties thresholds = new AlertThresholdsProperties();
            thresholds.setFailedRunsThreshold(1L);
            RuntimeAlertEvaluator firingEvaluator = new RuntimeAlertEvaluator(
                () -> snapshot(2L), thresholds);
            RuntimeAlertEvaluator quietEvaluator = new RuntimeAlertEvaluator(
                () -> snapshot(1L), thresholds);
            AlertWebhookSettings settings = new AlertWebhookSettings(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/alerts"),
                "alert-token", Duration.ofSeconds(2));
            Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
            AlertWebhookDeliveryService service =
                new AlertWebhookDeliveryService(firingEvaluator, settings, JSON, clock);

            AlertDeliveryView delivered = service.deliver();
            assertEquals(new AlertDeliveryView(true, 1), delivered);
            assertEquals(1, requests.size());
            Captured request = requests.get(0);
            assertEquals("POST", request.method());
            assertEquals("Bearer alert-token", request.authorization());
            assertEquals("application/json", request.contentType());
            var body = JSON.readTree(request.body());
            assertEquals("failed-runs", body.get("alerts").get(0).get("name").asString());
            assertEquals(2, body.get("alerts").get(0).get("value").asLong());
            assertEquals(1, body.get("alerts").get(0).get("threshold").asLong());
            assertEquals("2026-12-26T08:00:00Z", body.get("generatedAt").asString());
            assertFalse(request.body().contains("arguments"));

            AlertWebhookDeliveryService quietService =
                new AlertWebhookDeliveryService(quietEvaluator, settings, JSON, clock);
            assertEquals(new AlertDeliveryView(false, 0), quietService.deliver());
            assertEquals(1, requests.size());

            status.set(503);
            PlatformException failure = assertThrows(PlatformException.class, service::deliver);
            assertEquals(PlatformException.Code.INTERNAL, failure.code());
            assertEquals("Alert webhook delivery failed", failure.getMessage());
            assertFalse(failure.getMessage().contains("sensitive-upstream-body"));
            assertEquals(2, requests.size());
        } finally {
            server.stop(0);
        }

        assertThrows(IllegalArgumentException.class, () -> new AlertWebhookSettings(
            URI.create("http://127.0.0.1:1/alerts?token=bad"), null, Duration.ofSeconds(1)));
        AlertWebhookProperties missingUrl = new AlertWebhookProperties();
        missingUrl.setEnabled(true);
        assertThrows(IllegalArgumentException.class, missingUrl::toSettings);
    }

    @Test
    void schedulerTickSwallowsDeliveryFailureAndCanRetryOnTheNextTick() throws Exception {
        AtomicInteger status = new AtomicInteger(503);
        List<Captured> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/alerts", exchange -> handle(exchange, requests, status));
        server.start();
        try {
            AlertThresholdsProperties thresholds = new AlertThresholdsProperties();
            thresholds.setFailedRunsThreshold(1L);
            RuntimeAlertEvaluator evaluator = new RuntimeAlertEvaluator(
                () -> snapshot(2L), thresholds);
            AlertWebhookSettings settings = new AlertWebhookSettings(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/alerts"),
                null, Duration.ofSeconds(2));
            AlertWebhookDeliveryService delivery = new AlertWebhookDeliveryService(
                evaluator, settings, JSON, Clock.fixed(NOW, ZoneOffset.UTC));
            AlertWebhookScheduler scheduler =
                new AlertWebhookScheduler(
                    delivery, Duration.ofSeconds(1), Clock.fixed(NOW, ZoneOffset.UTC));

            scheduler.tick();
            AlertWebhookRuntimeStatus failed = scheduler.runtimeStatus();
            assertEquals(NOW, failed.lastAttemptAt());
            assertTrue(failed.lastFailureAt() != null);
            assertEquals("PlatformException", failed.lastError());
            assertEquals(1, requests.size());
            status.set(204);
            scheduler.tick();
            AlertWebhookRuntimeStatus succeeded = scheduler.runtimeStatus();
            assertTrue(succeeded.lastError() == null);
            assertTrue(succeeded.lastSuccessAt() != null);
            assertTrue(succeeded.lastDelivered());
            assertEquals(1, succeeded.lastAlerts());
            assertEquals(2, requests.size());
            scheduler.close();
        } finally {
            server.stop(0);
        }

        assertThrows(NullPointerException.class,
            () -> new AlertWebhookScheduler(null, Duration.ofSeconds(1)));
        AlertWebhookProperties properties = new AlertWebhookProperties();
        properties.getSchedule().setEnabled(true);
        properties.getSchedule().setIntervalMs(999);
        assertThrows(IllegalArgumentException.class, properties::scheduleInterval);
    }

    private static RuntimeMetricsSnapshot snapshot(long failedRuns) {
        return new RuntimeMetricsSnapshot(
            Map.of("failed", failedRuns), Map.of(), Map.of(),
            1, 0, 0, Map.of(), 0, 0, 0);
    }

    private static void handle(
        HttpExchange exchange,
        List<Captured> requests,
        AtomicInteger status
    ) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Captured(
            exchange.getRequestMethod(),
            exchange.getRequestHeaders().getFirst("Authorization"),
            exchange.getRequestHeaders().getFirst("Content-Type"),
            body
        ));
        int responseStatus = status.get();
        byte[] response = responseStatus >= 400
            ? "sensitive-upstream-body".getBytes(StandardCharsets.UTF_8) : new byte[0];
        exchange.sendResponseHeaders(responseStatus, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private record Captured(
        String method,
        String authorization,
        String contentType,
        String body
    ) {
    }
}
