package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

public record ToolCallAuditTimelineView(
    Instant from,
    Instant to,
    String bucket,
    List<ToolCallAuditBucketView> buckets
) {
}
