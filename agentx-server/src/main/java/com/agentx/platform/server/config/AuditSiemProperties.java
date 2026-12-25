package com.agentx.platform.server.config;

import com.agentx.platform.server.audit.AuditSiemSettings;
import com.agentx.platform.server.audit.AuditSiemScheduleSettings;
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

    public int getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public Schedule getSchedule() {
        return schedule;
    }

    public void setSchedule(Schedule schedule) {
        this.schedule = schedule == null ? new Schedule() : schedule;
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

    /**
     * Returns null when the optional internal scheduler is disabled. The
     * maximum retained lease must exceed both the poll interval and the HTTP
     * request timeout so a slow delivery cannot be picked up by a second
     * instance while it is still running.
     */
    public AuditSiemScheduleSettings toScheduleSettings(Duration requestTimeout) {
        if (!schedule.isEnabled()) {
            return null;
        }
        long intervalMs = schedule.getIntervalMs();
        long leaseMs = Math.max(intervalMs * 2, requestTimeout.toMillis() + 5_000);
        return new AuditSiemScheduleSettings(
            schedule.getTenantId(),
            schedule.getWorkspaceId(),
            schedule.getAgentId(),
            Duration.ofMillis(intervalMs),
            Duration.ofMillis(leaseMs)
        );
    }

    public static class Schedule {

        private boolean enabled;
        private String tenantId;
        private String workspaceId;
        private String agentId;
        private long intervalMs = 60_000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getWorkspaceId() {
            return workspaceId;
        }

        public void setWorkspaceId(String workspaceId) {
            this.workspaceId = workspaceId;
        }

        public String getAgentId() {
            return agentId;
        }

        public void setAgentId(String agentId) {
            this.agentId = agentId;
        }

        public long getIntervalMs() {
            return intervalMs;
        }

        public void setIntervalMs(long intervalMs) {
            this.intervalMs = intervalMs;
        }
    }
}
