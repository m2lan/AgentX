package com.agentx.platform.core.audit;

import java.time.Instant;
import java.util.List;

/**
 * Non-empty UTC-aligned buckets of aggregated tool-call audit metadata.
 */
public record ToolCallAuditTimeline(
    Instant from,
    Instant to,
    String bucket,
    List<ToolCallAuditBucket> buckets
) {

    public ToolCallAuditTimeline {
        buckets = List.copyOf(buckets);
    }
}
