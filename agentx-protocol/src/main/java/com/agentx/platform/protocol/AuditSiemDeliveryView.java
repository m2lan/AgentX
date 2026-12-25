package com.agentx.platform.protocol;

/**
 * Result of one bounded audit metadata delivery to the configured SIEM
 * webhook. The caller continues with the existing audit cursor header when
 * more rows remain.
 */
public record AuditSiemDeliveryView(
    boolean delivered,
    int rows
) {
}
