package com.agentx.platform.server.observability;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AlertDeliveryView;
import com.agentx.platform.protocol.RuntimeAlertView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.Objects;

/**
 * Manually pushes the current aggregate alert evaluation to the configured
 * webhook. It runs in the admin request thread, has no retry/history/dedupe,
 * and never sends when there are no firing rules.
 */
public final class AlertWebhookDeliveryService {

    private static final Logger log =
        LoggerFactory.getLogger(AlertWebhookDeliveryService.class);

    private final RuntimeAlertEvaluator alerts;
    private final AlertWebhookSettings settings;
    private final ObjectMapper json;
    private final Clock clock;
    private final HttpClient http;

    public AlertWebhookDeliveryService(
        RuntimeAlertEvaluator alerts,
        AlertWebhookSettings settings,
        ObjectMapper json,
        Clock clock
    ) {
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.json = Objects.requireNonNull(json, "json");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(settings.requestTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    public AlertDeliveryView deliver() {
        RuntimeAlertView view = alerts.evaluate(clock);
        if (view.alerts().isEmpty()) {
            return new AlertDeliveryView(false, 0);
        }
        byte[] payload;
        try {
            payload = json.writeValueAsBytes(view);
        } catch (Exception exception) {
            throw PlatformException.internal("Alert webhook delivery failed", null);
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(settings.url())
            .timeout(settings.requestTimeout())
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(payload));
        if (settings.bearerToken() != null) {
            request.header("Authorization", "Bearer " + settings.bearerToken());
        }
        try {
            HttpResponse<Void> response =
                http.send(request.build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw PlatformException.internal("Alert webhook delivery failed", null);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("Alert webhook delivery interrupted");
            throw PlatformException.internal("Alert webhook delivery failed", null);
        } catch (IOException failure) {
            log.warn("Alert webhook delivery failed ({})", failure.getClass().getSimpleName());
            throw PlatformException.internal("Alert webhook delivery failed", null);
        }
        return new AlertDeliveryView(true, view.alerts().size());
    }
}
