package com.agentx.platform.server.observability;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.metrics.ModelCostLine;
import com.agentx.platform.core.metrics.ModelCostSummary;
import com.agentx.platform.core.metrics.ModelCostSummaryStore;
import com.agentx.platform.protocol.ModelCostLineView;
import com.agentx.platform.protocol.ModelCostReportView;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Admin-only bounded aggregation of recorded model.cost events. It is a
 * reporting helper for reconciliation, not a provider invoice or ledger.
 */
public final class ModelCostReportingService {

    private static final Duration MAX_WINDOW = Duration.ofDays(31);

    private final ModelCostSummaryStore store;

    public ModelCostReportingService(ModelCostSummaryStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public ModelCostReportView report(Instant from, Instant to) {
        if (from == null || to == null) {
            throw PlatformException.invalid(
                "from and to must be ISO-8601 instants (UTC, e.g. 2026-12-26T00:00:00Z)");
        }
        if (from.isAfter(to)) {
            throw PlatformException.invalid("from must not be after to");
        }
        if (to.isAfter(from.plus(MAX_WINDOW))) {
            throw PlatformException.invalid("time window must be at most 31 days");
        }
        ModelCostSummary summary = store.summarize(from, to);
        if (summary.truncated()) {
            throw PlatformException.invalid(
                "model cost report window contains too many events; narrow the range");
        }
        return new ModelCostReportView(
            from,
            to,
            summary.events(),
            summary.models().stream().map(ModelCostReportingService::view).toList(),
            summary.totalByCurrency()
        );
    }

    private static ModelCostLineView view(ModelCostLine line) {
        return new ModelCostLineView(
            line.modelName(), line.currency(), line.events(),
            line.inputTokens(), line.outputTokens(),
            line.inputCost(), line.outputCost(), line.totalCost()
        );
    }
}
