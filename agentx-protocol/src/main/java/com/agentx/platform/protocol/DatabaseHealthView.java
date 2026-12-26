package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Admin-only database connectivity probe result. Contains no credentials,
 * driver details or database exception text.
 */
public record DatabaseHealthView(
    boolean reachable,
    Instant checkedAt
) {
}
