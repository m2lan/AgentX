package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Admin-only aggregate readiness view. It contains only database reachability,
 * the build version and the probe timestamp; never credentials or host details.
 */
public record AdminHealthView(
    boolean databaseReachable,
    String version,
    Instant checkedAt
) {
}
