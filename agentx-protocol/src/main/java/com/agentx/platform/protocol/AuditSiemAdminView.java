package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Admin-only read view of the SIEM scheduler cursor/lease. Contains no
 * webhook URL, bearer token, audit rows or principal identity.
 */
public record AuditSiemAdminView(
    boolean enabled,
    boolean scheduleEnabled,
    boolean cursorPresent,
    boolean leaseActive,
    Instant leaseUntil,
    Instant updatedAt
) {
}
