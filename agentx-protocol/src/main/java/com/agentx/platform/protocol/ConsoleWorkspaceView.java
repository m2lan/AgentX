package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

public record ConsoleWorkspaceView(
    String username,
    String tenantId,
    String workspaceId,
    List<String> modelOptions,
    List<ConsoleModelOptionView> modelDetails,
    Connectors connectors,
    Health health,
    boolean approvalEntryAvailable
) {

    public record Connectors(
        boolean httpEnabled,
        int httpReadOnlyTools,
        int httpWriteTools,
        boolean mcpEnabled,
        int mcpReadOnlyTools,
        int mcpWriteTools
    ) {
    }

    public record Health(boolean databaseReachable, Instant checkedAt) {
    }
}
