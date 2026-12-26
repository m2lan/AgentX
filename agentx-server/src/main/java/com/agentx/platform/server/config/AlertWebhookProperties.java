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
    private Schedule schedule = new Schedule();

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

    public Schedule getSchedule() {
        return schedule;
    }

    public void setSchedule(Schedule schedule) {
        this.schedule = schedule == null ? new Schedule() : schedule;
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

    /**
     * Optional background delivery interval. The webhook must also be enabled
     * (validated by the scheduler bean's dependency).
     */
    public Duration scheduleInterval() {
        if (!schedule.isEnabled()) {
            return null;
        }
        long interval = schedule.getIntervalMs();
        if (interval < 1000 || interval > 86_400_000) {
            throw new IllegalArgumentException(
                "agentx.alerts.webhook.schedule.interval-ms must be between 1000 and 86400000");
        }
        return Duration.ofMillis(interval);
    }

    public static class Schedule {

        private boolean enabled;
        private long intervalMs = 60_000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getIntervalMs() {
            return intervalMs;
        }

        public void setIntervalMs(long intervalMs) {
            this.intervalMs = intervalMs;
        }
    }
}
