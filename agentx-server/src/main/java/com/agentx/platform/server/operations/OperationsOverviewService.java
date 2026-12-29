package com.agentx.platform.server.operations;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.metrics.ModelCostLine;
import com.agentx.platform.core.metrics.ModelCostSummary;
import com.agentx.platform.core.metrics.ModelCostSummaryStore;
import com.agentx.platform.core.operations.DeliveryStatus;
import com.agentx.platform.core.operations.DeliveryStatusStore;
import com.agentx.platform.core.operations.OperationsCounts;
import com.agentx.platform.core.operations.OperationsOverviewStore;
import com.agentx.platform.protocol.DatabaseHealthView;
import com.agentx.platform.protocol.ModelCostLineView;
import com.agentx.platform.protocol.ModelCostReportView;
import com.agentx.platform.protocol.OperationsOverviewView;
import com.agentx.platform.protocol.RuntimeAlertView;
import com.agentx.platform.server.observability.RuntimeAlertEvaluator;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Assembles the read-only console operations overview from scoped durable
 * counters, delivery metadata, the SIEM cursor, the current in-memory alert
 * snapshot and a bounded cost window. Tenant/workspace always come from the
 * authenticated console session supplied by the controller.
 */
public final class OperationsOverviewService {

    /** Bounded cost aggregation window shown in the overview. */
    public static final Duration COST_WINDOW = Duration.ofHours(24);

    private final OperationsOverviewStore counters;
    private final DeliveryStatusStore deliveries;
    private final AuditSiemCursorStore siemCursors;
    private final RuntimeAlertEvaluator alerts;
    private final ModelCostSummaryStore costs;
    private final JdbcTemplate jdbc;
    private final int configuredConcurrency;
    private final Clock clock;

    public OperationsOverviewService(
        OperationsOverviewStore counters,
        DeliveryStatusStore deliveries,
        AuditSiemCursorStore siemCursors,
        RuntimeAlertEvaluator alerts,
        ModelCostSummaryStore costs,
        JdbcTemplate jdbc,
        int configuredConcurrency,
        Clock clock
    ) {
        this.counters = Objects.requireNonNull(counters, "counters");
        this.deliveries = Objects.requireNonNull(deliveries, "deliveries");
        this.siemCursors = Objects.requireNonNull(siemCursors, "siemCursors");
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.costs = Objects.requireNonNull(costs, "costs");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.configuredConcurrency = configuredConcurrency;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public OperationsOverviewView overview(String tenantId, String workspaceId) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Instant now = clock.instant();
        OperationsCounts counts = counters.counts(tenantId, workspaceId, now);
        OperationsOverviewView.WorkerView workers = new OperationsOverviewView.WorkerView(
            configuredConcurrency,
            counts.leasedRuns(),
            counts.expiredLeaseRuns(),
            counts.runsByStatus().getOrDefault("queued", 0L)
        );

        RuntimeAlertView alertView = alerts.evaluate(clock);

        OperationsOverviewView.SiemCursorView cursorView = siemCursors.status()
            .map(status -> new OperationsOverviewView.SiemCursorView(
                status.cursorToken() != null,
                status.lockedUntil() != null && status.lockedUntil().isAfter(now),
                status.lockedUntil(),
                status.updatedAt()))
            .orElseGet(() -> new OperationsOverviewView.SiemCursorView(
                false, false, null, null));

        List<OperationsOverviewView.DeliveryStatusView> deliveryViews = new ArrayList<>();
        for (DeliveryStatus status : deliveries.listByScope(tenantId, workspaceId)) {
            deliveryViews.add(deliveryView(status, false));
        }
        // The alert webhook is a global, evaluation-driven channel. Its status
        // row uses the fixed system scope and contains no tenant data.
        deliveries.find(
                DeliveryStatusStore.CHANNEL_ALERT_WEBHOOK,
                DeliveryStatusStore.SYSTEM_TENANT,
                DeliveryStatusStore.SYSTEM_WORKSPACE)
            .ifPresent(status -> deliveryViews.add(deliveryView(status, true)));

        Instant from = now.minus(COST_WINDOW);
        ModelCostSummary summary = costs.summarize(tenantId, workspaceId, from, now);
        List<ModelCostLineView> lines = summary.models().stream()
            .map(OperationsOverviewService::costLine)
            .toList();
        ModelCostReportView costView = new ModelCostReportView(
            from, now, summary.events(), lines, summary.totalByCurrency());

        return new OperationsOverviewView(
            tenantId,
            workspaceId,
            new DatabaseHealthView(databaseReachable(), now),
            counts.runsByStatus(),
            workers,
            counts.approvalsByStatus(),
            counts.knowledgeDocumentsByStatus(),
            alertView,
            cursorView,
            deliveryViews,
            costView
        );
    }

    private boolean databaseReachable() {
        try {
            Integer value = jdbc.queryForObject("SELECT 1", Integer.class);
            return value != null && value == 1;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static OperationsOverviewView.DeliveryStatusView deliveryView(
        DeliveryStatus status,
        boolean systemScoped
    ) {
        return new OperationsOverviewView.DeliveryStatusView(
            status.channel(),
            systemScoped,
            status.lastStatus().name(),
            status.lastAttemptAt(),
            status.lastSuccessAt(),
            status.consecutiveFailures(),
            status.lastErrorCode() == null ? null : status.lastErrorCode().name()
        );
    }

    private static ModelCostLineView costLine(ModelCostLine line) {
        return new ModelCostLineView(
            line.modelName(), line.currency(), line.events(),
            line.inputTokens(), line.outputTokens(),
            line.inputCost(), line.outputCost(), line.totalCost());
    }
}
