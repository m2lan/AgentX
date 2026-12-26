package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Optional aggregate metric thresholds for the pull-based admin alert view.
 * A null threshold disables that rule; 0 means alert when the count is above 0.
 */
@ConfigurationProperties(prefix = "agentx.alerts")
public class AlertThresholdsProperties {

    private Long failedRunsThreshold;
    private Long failedToolEventsThreshold;
    private Long pendingApprovalsThreshold;

    public Long getFailedRunsThreshold() {
        return failedRunsThreshold;
    }

    public void setFailedRunsThreshold(Long failedRunsThreshold) {
        this.failedRunsThreshold = failedRunsThreshold;
    }

    public Long getFailedToolEventsThreshold() {
        return failedToolEventsThreshold;
    }

    public void setFailedToolEventsThreshold(Long failedToolEventsThreshold) {
        this.failedToolEventsThreshold = failedToolEventsThreshold;
    }

    public Long getPendingApprovalsThreshold() {
        return pendingApprovalsThreshold;
    }

    public void setPendingApprovalsThreshold(Long pendingApprovalsThreshold) {
        this.pendingApprovalsThreshold = pendingApprovalsThreshold;
    }
}
