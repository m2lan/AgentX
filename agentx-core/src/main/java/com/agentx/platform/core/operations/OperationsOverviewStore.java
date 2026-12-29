package com.agentx.platform.core.operations;

import java.time.Instant;

/**
 * Read-only scoped counters for the console operations overview.
 */
public interface OperationsOverviewStore {

    /**
     * @param tenantId server-side session tenant (never a request parameter)
     * @param workspaceId server-side session workspace
     * @param now reference instant for active/expired worker lease counts
     */
    OperationsCounts counts(String tenantId, String workspaceId, Instant now);
}
