package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Admin-only read-only application build and process identity. Contains no
 * credentials, environment variables, filesystem paths or host details.
 */
public record ApplicationInfoView(
    String version,
    String javaVersion,
    Instant startedAt,
    long uptimeSeconds,
    Instant checkedAt
) {
}
