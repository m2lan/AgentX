package com.agentx.platform.core.audit;

import com.agentx.platform.protocol.RunEventTypes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Streams tool-call lifecycle events into fixed-size counters without keeping
 * the event rows in memory. Tool groups are ordered by total events descending
 * and then by tool name so the summary is deterministic.
 */
public final class ToolCallAuditSummaryAccumulator {

    private static final String UNKNOWN_TOOL = "unknown-tool";

    private final Map<String, long[]> countsByTool = new HashMap<>();
    private long started;
    private long completed;
    private long failed;

    public void add(String eventType, String toolName) {
        int index;
        if (RunEventTypes.TOOL_CALL_STARTED.equals(eventType)) {
            started++;
            index = 0;
        } else if (RunEventTypes.TOOL_CALL_COMPLETED.equals(eventType)) {
            completed++;
            index = 1;
        } else if (RunEventTypes.TOOL_CALL_FAILED.equals(eventType)) {
            failed++;
            index = 2;
        } else {
            throw new IllegalArgumentException("Unsupported tool-call audit event type");
        }
        String name = toolName == null || toolName.isBlank() ? UNKNOWN_TOOL : toolName;
        countsByTool.computeIfAbsent(name, ignored -> new long[3])[index]++;
    }

    public ToolCallAuditSummary finish() {
        List<ToolCallAuditToolSummary> tools = new ArrayList<>(countsByTool.size());
        for (Map.Entry<String, long[]> entry : countsByTool.entrySet()) {
            long[] counts = entry.getValue();
            tools.add(new ToolCallAuditToolSummary(
                entry.getKey(),
                counts[0] + counts[1] + counts[2],
                counts[0],
                counts[1],
                counts[2]
            ));
        }
        tools.sort(Comparator.comparingLong(ToolCallAuditToolSummary::totalEvents).reversed()
            .thenComparing(ToolCallAuditToolSummary::toolName));
        return new ToolCallAuditSummary(
            started + completed + failed,
            started,
            completed,
            failed,
            tools
        );
    }
}
