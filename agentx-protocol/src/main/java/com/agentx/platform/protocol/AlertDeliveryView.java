package com.agentx.platform.protocol;

/**
 * Result of explicit admin-key alert webhook delivery. Delivery is synchronous
 * in the caller's request and does not imply promised consumer processing.
 */
public record AlertDeliveryView(boolean delivered, int alerts) {
}
