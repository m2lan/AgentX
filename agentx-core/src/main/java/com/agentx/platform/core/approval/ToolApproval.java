package com.agentx.platform.core.approval;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Durable record of one write-tool request awaiting a human decision. Arguments
 * are stored for the authenticated owner's approval screen and never copied
 * into public tool events.
 */
public record ToolApproval(
    String approvalId,
    String runId,
    String toolCallId,
    String toolName,
    Map<String, Object> arguments,
    ToolApprovalStatus status,
    Instant createdAt,
    Instant decidedAt,
    String decidedBy,
    Instant completedAt,
    String error,
    String decisionReason
) {

    public ToolApproval {
        arguments = arguments == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        Objects.requireNonNull(approvalId, "approvalId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(toolCallId, "toolCallId");
        Objects.requireNonNull(toolName, "toolName");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    public ToolApproval(
        String approvalId,
        String runId,
        String toolCallId,
        String toolName,
        Map<String, Object> arguments,
        ToolApprovalStatus status,
        Instant createdAt,
        Instant decidedAt,
        String decidedBy,
        Instant completedAt,
        String error
    ) {
        this(approvalId, runId, toolCallId, toolName, arguments, status,
            createdAt, decidedAt, decidedBy, completedAt, error, null);
    }
}
