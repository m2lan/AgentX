package com.agentx.platform.server.config;

import com.agentx.platform.server.audit.AuditSiemSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

/**
 * Configuration for pushing bounded, tenant-scoped audit metadata to a SIEM
 * webhook. Disabled by default; the endpoint exists only when enabled.
 */
@ConfigurationProperties(prefix = "agentx.audit.siem")
public class AuditSiemProperties {

    private boolean enabled;
    private String url;
    private String bearerToken;
    private long requestTimeoutMs = 5_000;
    private int maxRows = 1_000;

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

    public int getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public AuditSiemSettings toSettings() {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.url is required when SIEM delivery is enabled");
        }
        URI parsed;
        try {
            parsed = URI.create(url.trim());
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.url must be a valid absolute http(s) URI");
        }
        return new AuditSiemSettings(
            parsed,
            bearerToken == null || bearerToken.isBlank() ? null : bearerToken,
            Duration.ofMillis(requestTimeoutMs),
            maxRows
        );
    }
}
