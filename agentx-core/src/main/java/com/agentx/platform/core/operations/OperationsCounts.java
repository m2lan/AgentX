package com.agentx.platform.core.operations;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Scoped, metadata-only operational counters read from durable tables.
 * Status keys are lowercase to match the existing runtime metrics snapshot.
 */
public record OperationsCounts(
    Map<String, Long> runsByStatus,
    Map<String, Long> approvalsByStatus,
    Map<String, Long> knowledgeDocumentsByStatus,
    long leasedRuns,
    long expiredLeaseRuns
) {

    public OperationsCounts {
        runsByStatus = immutableCopy(runsByStatus);
        approvalsByStatus = immutableCopy(approvalsByStatus);
        knowledgeDocumentsByStatus = immutableCopy(knowledgeDocumentsByStatus);
    }

    private static Map<String, Long> immutableCopy(Map<String, Long> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
