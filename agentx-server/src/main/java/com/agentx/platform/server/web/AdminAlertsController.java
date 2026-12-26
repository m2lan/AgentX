package com.agentx.platform.server.web;

import com.agentx.platform.protocol.RuntimeAlertView;
import com.agentx.platform.server.observability.RuntimeAlertEvaluator;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

/**
 * Admin-only point-in-time threshold evaluation over aggregate metrics.
 * It is a pull endpoint, not a background notifier or alert history.
 */
@RestController
@RequestMapping("/v1/admin/metrics")
public class AdminAlertsController {

    private final AdminKeyVerifier adminKeys;
    private final RuntimeAlertEvaluator alerts;
    private final Clock clock;

    public AdminAlertsController(
        AdminKeyVerifier adminKeys,
        RuntimeAlertEvaluator alerts,
        Clock clock
    ) {
        this.adminKeys = adminKeys;
        this.alerts = alerts;
        this.clock = clock;
    }

    @GetMapping("/alerts")
    public RuntimeAlertView alerts(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        return alerts.evaluate(clock);
    }
}
