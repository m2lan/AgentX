package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Safe admin-only read-only view of the SIEM scheduler's latest in-memory tick.
 */
public record AuditSiemRuntimeStatusView(
    boolean scheduleEnabled,
    boolean schedulerPresent,
    Instant lastAttemptAt,
    Instant lastSuccessAt,
    Instant lastFailureAt,
    String lastError,
    int lastRows,
    boolean lastLeaseSkipped
) {
}
