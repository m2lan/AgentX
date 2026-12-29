package com.agentx.platform.core.execution;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Application service around the write-execution ledger. It never invokes a
 * write tool: it only occupies and settles the durable execution record so the
 * runtime can enforce "claim before call, classify the receipt, never retry an
 * unknown outcome".
 */
public final class WriteExecutionLedger {

    private final WriteExecutionStore store;
    private final Clock clock;

    public WriteExecutionLedger(WriteExecutionStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public static WriteExecutionLedger inMemory() {
        return new WriteExecutionLedger(
            new InMemoryWriteExecutionStore(), Clock.systemUTC());
    }

    /**
     * Creates and claims the sole execution attempt for an APPROVED approval.
     *
     * @return the EXECUTING record, or empty when an execution already exists
     *         for this approval and the write tool must not be called
     */
    public Optional<WriteExecutionRecord> begin(
        ToolApproval approval,
        ToolInvocation invocation
    ) {
        Objects.requireNonNull(approval, "approval");
        Objects.requireNonNull(invocation, "invocation");
        if (approval.status() != ToolApprovalStatus.APPROVED) {
            throw new IllegalStateException(
                "Write execution can only begin for an APPROVED approval");
        }
        ToolInvocationContext context = Objects.requireNonNull(
            invocation.context(), "tool invocation context");
        if (!approval.runId().equals(context.runId())) {
            throw new IllegalArgumentException("Approval and invocation belong to different runs");
        }
        Instant now = clock.instant();
        String executionId = "wxe_" + UUID.randomUUID().toString().replace("-", "");
        WriteExecutionRecord pending = WriteExecutionRecord.pending(
            executionId,
            approval.approvalId(),
            approval.runId(),
            approval.toolCallId(),
            approval.toolName(),
            context.tenantId(),
            context.workspaceId(),
            context.agentId(),
            context.externalUserId(),
            now);
        if (!store.begin(pending, now)) {
            return Optional.empty();
        }
        return Optional.of(pending.claimed(now));
    }

    /**
     * Settles the execution from the actual tool result. Success records a
     * safe receipt digest. Any uncertain result is UNKNOWN_OUTCOME; a
     * definitive tool failure is FAILED.
     */
    public WriteExecutionRecord finish(String executionId, ToolResult result) {
        Objects.requireNonNull(result, "result");
        Instant now = clock.instant();
        WriteExecutionStatus status;
        ToolFailureKind failureClass;
        if (result.success()) {
            status = WriteExecutionStatus.SUCCEEDED;
            failureClass = null;
        } else if (result.uncertain()) {
            status = WriteExecutionStatus.UNKNOWN_OUTCOME;
            failureClass = result.failureKind();
        } else {
            status = WriteExecutionStatus.FAILED;
            failureClass = result.failureKind();
        }
        return store.finish(
            executionId, status, receiptDigest(result.content()), failureClass, now);
    }

    /**
     * Settles an execution whose tool implementation threw or returned an
     * unusable receipt. The side effect is treated as possibly applied.
     */
    public WriteExecutionRecord finishUnknown(
        String executionId,
        ToolFailureKind failureClass,
        String safeReceipt
    ) {
        ToolFailureKind kind = Objects.requireNonNull(failureClass, "failureClass");
        if (!kind.uncertain()) {
            throw new IllegalArgumentException("failureClass must be an uncertain classification");
        }
        return store.finish(
            executionId,
            WriteExecutionStatus.UNKNOWN_OUTCOME,
            receiptDigest(safeReceipt),
            kind,
            clock.instant());
    }

    public Optional<WriteExecutionRecord> findById(String executionId) {
        return store.findById(executionId);
    }

    public Optional<WriteExecutionRecord> findByApprovalId(String approvalId) {
        return store.findByApprovalId(approvalId);
    }

    /**
     * SHA-256 digest of a safe tool receipt. The receipt body itself is never
     * persisted in the ledger.
     */
    public static String receiptDigest(String safeReceipt) {
        if (safeReceipt == null) {
            return null;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(safeReceipt.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
