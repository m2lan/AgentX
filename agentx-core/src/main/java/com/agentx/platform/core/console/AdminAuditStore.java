package com.agentx.platform.core.console;

import java.time.Instant;
import java.util.List;

/**
 * Durable append-only console administration audit. Queries are scoped by the
 * authenticated workspace and use keyset pagination, never offset.
 */
public interface AdminAuditStore {

    void append(AdminAuditEntry entry);

    List<AdminAuditEntry> findForScope(
        String tenantId,
        String workspaceId,
        Instant beforeOccurredAt,
        String beforeAuditId,
        int limit
    );
}
