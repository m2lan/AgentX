package com.agentx.platform.server.audit;

import java.time.Instant;

/**
 * In-memory status of the optional SIEM scheduler's latest tick. This is not
 * durable delivery history and never contains webhook or audit row data.
 */
public record AuditSiemRuntimeStatus(
    Instant lastAttemptAt,
    Instant lastSuccessAt,
    Instant lastFailureAt,
    String lastError,
    int lastRows,
    boolean lastLeaseSkipped
) {
}
