package com.agentx.platform.core.execution;

import com.agentx.platform.core.tool.ToolFailureKind;

import java.time.Instant;
import java.util.Objects;

/**
 * Durable ledger row for one approved write-tool call.
 *
 * <p>The row deliberately excludes tool arguments, request headers, credentials
 * and upstream response bodies. {@code receiptDigest} is a SHA-256 digest of
 * the safe tool receipt, and {@code failureClass} is a fixed classification
 * enum rather than upstream error text.</p>
 */
public record WriteExecutionRecord(
    String executionId,
    String approvalId,
    String runId,
    String toolCallId,
    String toolName,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    WriteExecutionStatus status,
    String idempotencyKey,
    String receiptDigest,
    ToolFailureKind failureClass,
    int attemptCount,
    Instant createdAt,
    Instant updatedAt,
    Instant finishedAt,
    String resolvedBy,
    Instant resolvedAt,
    String resolutionNote
) {

    public static final int MAX_NOTE_LENGTH = 500;

    public WriteExecutionRecord {
        requireText(executionId, "executionId");
        requireText(approvalId, "approvalId");
        requireText(runId, "runId");
        requireText(toolCallId, "toolCallId");
        requireText(toolName, "toolName");
        requireText(tenantId, "tenantId");
        requireText(workspaceId, "workspaceId");
        requireText(agentId, "agentId");
        requireText(externalUserId, "externalUserId");
        requireText(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (attemptCount < 0) {
            throw new IllegalArgumentException("attemptCount must not be negative");
        }
        if (failureClass != null && failureClass == ToolFailureKind.NONE) {
            throw new IllegalArgumentException("failureClass must be a failure classification");
        }
        if (resolutionNote != null && resolutionNote.length() > MAX_NOTE_LENGTH) {
            throw new IllegalArgumentException(
                "resolutionNote must be at most " + MAX_NOTE_LENGTH + " characters");
        }
        if (status.awaitingExecution() && attemptCount != 0) {
            throw new IllegalArgumentException(
                "PENDING_EXECUTION must not have execution attempts");
        }
        if (status == WriteExecutionStatus.EXECUTING && attemptCount < 1) {
            throw new IllegalArgumentException("EXECUTING requires at least one attempt");
        }
        if (status.finished() && finishedAt == null) {
            throw new IllegalArgumentException("A finished execution requires finishedAt");
        }
        if (status == WriteExecutionStatus.SUCCEEDED && failureClass != null) {
            throw new IllegalArgumentException("A successful execution must not carry a failure class");
        }
        if ((status == WriteExecutionStatus.FAILED
            || status == WriteExecutionStatus.UNKNOWN_OUTCOME) && failureClass == null) {
            throw new IllegalArgumentException(
                status + " requires a failure classification");
        }
        if (status.resolved()) {
            requireText(resolvedBy, "resolvedBy");
            requireText(resolutionNote, "resolutionNote");
            Objects.requireNonNull(resolvedAt, "resolvedAt");
        }
    }

    /**
     * Builds a new PENDING_EXECUTION record. The approval id doubles as the
     * upstream idempotency key.
     */
    public static WriteExecutionRecord pending(
        String executionId,
        String approvalId,
        String runId,
        String toolCallId,
        String toolName,
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId,
        Instant now
    ) {
        return new WriteExecutionRecord(
            executionId, approvalId, runId, toolCallId, toolName,
            tenantId, workspaceId, agentId, externalUserId,
            WriteExecutionStatus.PENDING_EXECUTION, approvalId,
            null, null, 0, now, now, null, null, null, null);
    }

    public WriteExecutionRecord claimed(Instant at) {
        if (status != WriteExecutionStatus.PENDING_EXECUTION) {
            throw new IllegalStateException(
                "Only PENDING_EXECUTION can be claimed; was " + status);
        }
        Instant timestamp = Objects.requireNonNull(at, "at");
        return new WriteExecutionRecord(
            executionId, approvalId, runId, toolCallId, toolName,
            tenantId, workspaceId, agentId, externalUserId,
            WriteExecutionStatus.EXECUTING, idempotencyKey,
            null, null, attemptCount + 1, createdAt, timestamp, null,
            null, null, null);
    }

    public WriteExecutionRecord finished(
        WriteExecutionStatus terminal,
        String receipt,
        ToolFailureKind failure,
        Instant at
    ) {
        if (!status.canTransitionTo(terminal) || status != WriteExecutionStatus.EXECUTING) {
            throw new IllegalStateException(
                "Cannot finish execution from " + status + " to " + terminal);
        }
        Instant timestamp = Objects.requireNonNull(at, "at");
        return new WriteExecutionRecord(
            executionId, approvalId, runId, toolCallId, toolName,
            tenantId, workspaceId, agentId, externalUserId,
            terminal, idempotencyKey, receipt, failure, attemptCount,
            createdAt, timestamp, timestamp, null, null, null);
    }

    public WriteExecutionRecord resolved(
        WriteExecutionStatus resolution,
        String by,
        String note,
        Instant at
    ) {
        requireText(by, "resolvedBy");
        requireText(note, "resolutionNote");
        if (status != WriteExecutionStatus.UNKNOWN_OUTCOME
            || (resolution != WriteExecutionStatus.RESOLVED_SUCCEEDED
                && resolution != WriteExecutionStatus.RESOLVED_FAILED)) {
            throw new IllegalStateException(
                "Only UNKNOWN_OUTCOME can be resolved; was " + status);
        }
        Instant timestamp = Objects.requireNonNull(at, "at");
        return new WriteExecutionRecord(
            executionId, approvalId, runId, toolCallId, toolName,
            tenantId, workspaceId, agentId, externalUserId,
            resolution, idempotencyKey, receiptDigest, failureClass, attemptCount,
            createdAt, timestamp, finishedAt, by, timestamp, note);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
