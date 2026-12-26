package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

/**
 * Admin-only point-in-time threshold evaluation. It is not an alert history or
 * push notification.
 */
public record RuntimeAlertView(
    Instant generatedAt,
    List<RuntimeAlertRuleView> alerts
) {
    public RuntimeAlertView {
        alerts = List.copyOf(alerts);
    }
}
