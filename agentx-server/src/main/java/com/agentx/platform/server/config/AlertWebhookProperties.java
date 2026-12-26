package com.agentx.platform.server.config;

import com.agentx.platform.server.observability.AlertWebhookSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

/**
 * Optional manual alert webhook. Disabled by default; when enabled the URL
 * and timeout are validated while creating the delivery bean.
 */
@ConfigurationProperties(prefix = "agentx.alerts.webhook")
public class AlertWebhookProperties {

    private boolean enabled;
    private String url;
    private String bearerToken;
    private long requestTimeoutMs = 5_000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getBearerToken() {
        return bearerToken;
    }

    public void setBearerToken(String bearerToken) {
        this.bearerToken = bearerToken;
    }

    public long getRequestTimeoutMs() {
        return requestTimeoutMs;
    }

    public void setRequestTimeoutMs(long requestTimeoutMs) {
        this.requestTimeoutMs = requestTimeoutMs;
    }

    public AlertWebhookSettings toSettings() {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(
                "agentx.alerts.webhook.url is required when alert delivery is enabled");
        }
        URI parsed;
        try {
            parsed = URI.create(url.trim());
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(
                "agentx.alerts.webhook.url must be a valid absolute http(s) URI");
        }
        return new AlertWebhookSettings(
            parsed,
            bearerToken == null || bearerToken.isBlank() ? null : bearerToken,
            Duration.ofMillis(requestTimeoutMs)
        );
    }
}
