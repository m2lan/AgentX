package com.agentx.platform.server.web;

import com.agentx.platform.protocol.AlertConfigurationView;
import com.agentx.platform.server.config.AlertThresholdsProperties;
import com.agentx.platform.server.config.AlertWebhookProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only read-only alert threshold/webhook configuration snapshot.
 */
@RestController
@RequestMapping("/v1/admin/metrics/alerts")
public class AlertConfigurationController {

    private final AdminKeyVerifier adminKeys;
    private final AlertThresholdsProperties thresholds;
    private final AlertWebhookProperties webhook;

    public AlertConfigurationController(
        AdminKeyVerifier adminKeys,
        AlertThresholdsProperties thresholds,
        AlertWebhookProperties webhook
    ) {
        this.adminKeys = adminKeys;
        this.thresholds = thresholds;
        this.webhook = webhook;
    }

    @GetMapping("/config")
    public AlertConfigurationView config(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        return new AlertConfigurationView(
            thresholds.getFailedRunsThreshold(),
            thresholds.getFailedToolEventsThreshold(),
            thresholds.getPendingApprovalsThreshold(),
            webhook.isEnabled(),
            webhook.getUrl() != null && !webhook.getUrl().isBlank(),
            webhook.getRequestTimeoutMs(),
            webhook.getSchedule().isEnabled(),
            webhook.getSchedule().getIntervalMs()
        );
    }
}
