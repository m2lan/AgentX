package com.agentx.platform.server.web;

import com.agentx.platform.protocol.AlertDeliveryView;
import com.agentx.platform.server.observability.AlertWebhookDeliveryService;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Explicit admin-triggered alert delivery. Only registered when the optional
 * webhook is enabled; never exposed through browser CORS.
 */
@RestController
@RequestMapping("/v1/admin/metrics")
@ConditionalOnProperty(
    prefix = "agentx.alerts.webhook", name = "enabled", havingValue = "true")
public class AdminAlertDeliveryController {

    private final AdminKeyVerifier adminKeys;
    private final AlertWebhookDeliveryService delivery;

    public AdminAlertDeliveryController(
        AdminKeyVerifier adminKeys,
        AlertWebhookDeliveryService delivery
    ) {
        this.adminKeys = adminKeys;
        this.delivery = delivery;
    }

    @PostMapping("/alerts/deliver")
    public AlertDeliveryView deliver(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        return delivery.deliver();
    }
}
