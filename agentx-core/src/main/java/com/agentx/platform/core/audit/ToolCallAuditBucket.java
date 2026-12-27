package com.agentx.platform.core.audit;

import java.time.Instant;

/**
 * One UTC-aligned time bucket of aggregated tool-call audit metadata.
 */
public record ToolCallAuditBucket(
    Instant bucketStart,
    ToolCallAuditSummary summary
) {
}
