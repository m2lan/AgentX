package com.agentx.platform.server.web;

import com.agentx.platform.protocol.AlertWebhookRuntimeStatusView;
import com.agentx.platform.server.observability.AlertWebhookRuntimeStatus;
import com.agentx.platform.server.observability.AlertWebhookScheduler;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only read-only visibility for the optional alert webhook scheduler's
 * latest in-memory tick. It never delivers, calls the webhook or exposes
 * webhook configuration/alert payloads.
 */
@RestController
@RequestMapping("/v1/admin/metrics/alerts")
public class AlertWebhookRuntimeController {

    private final AdminKeyVerifier adminKeys;
    private final Environment environment;
    private final ObjectProvider<AlertWebhookScheduler> schedulers;

    public AlertWebhookRuntimeController(
        AdminKeyVerifier adminKeys,
        Environment environment,
        ObjectProvider<AlertWebhookScheduler> schedulers
    ) {
        this.adminKeys = adminKeys;
        this.environment = environment;
        this.schedulers = schedulers;
    }

    @GetMapping("/runtime")
    public AlertWebhookRuntimeStatusView runtime(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean webhookEnabled = environment.getProperty(
            "agentx.alerts.webhook.enabled", Boolean.class, false);
        boolean scheduleEnabled = environment.getProperty(
            "agentx.alerts.webhook.schedule.enabled", Boolean.class, false);
        AlertWebhookScheduler scheduler = schedulers.getIfAvailable();
        if (scheduler == null) {
            return new AlertWebhookRuntimeStatusView(
                webhookEnabled, scheduleEnabled, false,
                null, null, null, null, false, 0);
        }
        AlertWebhookRuntimeStatus status = scheduler.runtimeStatus();
        return new AlertWebhookRuntimeStatusView(
            webhookEnabled,
            scheduleEnabled,
            true,
            status.lastAttemptAt(),
            status.lastSuccessAt(),
            status.lastFailureAt(),
            status.lastError(),
            status.lastDelivered(),
            status.lastAlerts()
        );
    }
}
