package com.agentx.platform.protocol;

import java.time.Instant;

public record ToolCallAuditBucketView(
    Instant bucketStart,
    ToolCallAuditSummaryView summary
) {
}
