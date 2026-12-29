package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Read-only console operations overview for the authenticated server-side
 * session scope. It contains only status counters, timestamps and fixed
 * channel/error enums: no API keys, endpoint URLs, prompts, arguments or
 * upstream response bodies are ever included.
 */
public record OperationsOverviewView(
    String tenantId,
    String workspaceId,
    DatabaseHealthView database,
    Map<String, Long> runsByStatus,
    WorkerView workers,
    Map<String, Long> approvalsByStatus,
    Map<String, Long> knowledgeDocumentsByStatus,
    RuntimeAlertView alerts,
    SiemCursorView siemCursor,
    List<DeliveryStatusView> deliveries,
    ModelCostReportView cost
) {

    public OperationsOverviewView {
        deliveries = List.copyOf(deliveries);
    }

    /**
     * Worker state derived from durable run leases; AgentX has no separate
     * worker registry. {@code configuredConcurrency} is this instance's
     * worker slot count, not a fleet-wide total.
     */
    public record WorkerView(
        int configuredConcurrency,
        long leasedRuns,
        long expiredLeases,
        long queuedRuns
    ) {
    }

    /**
     * SIEM cursor metadata without the opaque cursor token or audit rows.
     */
    public record SiemCursorView(
        boolean cursorPresent,
        boolean leaseActive,
        Instant leaseUntil,
        Instant updatedAt
    ) {
    }

    /**
     * Metadata-only delivery health. {@code systemScoped} marks the global
     * alert webhook channel, which carries no tenant/workspace data.
     */
    public record DeliveryStatusView(
        String channel,
        boolean systemScoped,
        String lastStatus,
        Instant lastAttemptAt,
        Instant lastSuccessAt,
        int consecutiveFailures,
        String lastErrorCode
    ) {
    }
}
