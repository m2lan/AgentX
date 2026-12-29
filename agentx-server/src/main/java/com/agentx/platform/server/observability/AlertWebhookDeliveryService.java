package com.agentx.platform.server.observability;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.operations.DeliveryErrorCode;
import com.agentx.platform.core.operations.DeliveryStatusStore;
import com.agentx.platform.protocol.AlertDeliveryView;
import com.agentx.platform.protocol.RuntimeAlertView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/**
 * Manually pushes the current aggregate alert evaluation to the configured
 * webhook. It runs in the admin request thread, has no retry/history/dedupe,
 * and never sends when there are no firing rules. Each real webhook attempt
 * records only a timestamp, fixed outcome and fixed error code in the global
 * alert channel status row; the URL, token and response body are never stored.
 */
public final class AlertWebhookDeliveryService {

    private static final Logger log =
        LoggerFactory.getLogger(AlertWebhookDeliveryService.class);

    private final RuntimeAlertEvaluator alerts;
    private final AlertWebhookSettings settings;
    private final ObjectMapper json;
    private final Clock clock;
    private final HttpClient http;
    private final DeliveryStatusStore statuses;

    public AlertWebhookDeliveryService(
        RuntimeAlertEvaluator alerts,
        AlertWebhookSettings settings,
        ObjectMapper json,
        Clock clock
    ) {
        this(alerts, settings, json, clock, null);
    }

    public AlertWebhookDeliveryService(
        RuntimeAlertEvaluator alerts,
        AlertWebhookSettings settings,
        ObjectMapper json,
        Clock clock,
        DeliveryStatusStore statuses
    ) {
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.json = Objects.requireNonNull(json, "json");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.statuses = statuses;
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
            recordFailure(DeliveryErrorCode.INTERNAL_ERROR);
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
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                recordFailure(classifyHttpStatus(status));
                throw PlatformException.internal("Alert webhook delivery failed", null);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            recordFailure(DeliveryErrorCode.NETWORK_ERROR);
            log.warn("Alert webhook delivery interrupted");
            throw PlatformException.internal("Alert webhook delivery failed", null);
        } catch (IOException failure) {
            recordFailure(failure instanceof HttpTimeoutException
                ? DeliveryErrorCode.TIMEOUT : DeliveryErrorCode.NETWORK_ERROR);
            log.warn("Alert webhook delivery failed ({})", failure.getClass().getSimpleName());
            throw PlatformException.internal("Alert webhook delivery failed", null);
        }
        recordSuccess();
        return new AlertDeliveryView(true, view.alerts().size());
    }

    private void recordSuccess() {
        if (statuses == null) {
            return;
        }
        try {
            Instant now = clock.instant();
            statuses.recordSuccess(
                DeliveryStatusStore.CHANNEL_ALERT_WEBHOOK,
                DeliveryStatusStore.SYSTEM_TENANT,
                DeliveryStatusStore.SYSTEM_WORKSPACE,
                now);
        } catch (RuntimeException failure) {
            log.warn("Delivery status update failed");
        }
    }

    private void recordFailure(DeliveryErrorCode code) {
        if (statuses == null) {
            return;
        }
        try {
            Instant now = clock.instant();
            statuses.recordFailure(
                DeliveryStatusStore.CHANNEL_ALERT_WEBHOOK,
                DeliveryStatusStore.SYSTEM_TENANT,
                DeliveryStatusStore.SYSTEM_WORKSPACE,
                now, code);
        } catch (RuntimeException failure) {
            log.warn("Delivery status update failed");
        }
    }

    private static DeliveryErrorCode classifyHttpStatus(int status) {
        if (status >= 300 && status < 400) {
            return DeliveryErrorCode.REDIRECT_BLOCKED;
        }
        if (status >= 400 && status < 500) {
            return DeliveryErrorCode.HTTP_4XX;
        }
        if (status >= 500) {
            return DeliveryErrorCode.HTTP_5XX;
        }
        return DeliveryErrorCode.INTERNAL_ERROR;
    }
}
