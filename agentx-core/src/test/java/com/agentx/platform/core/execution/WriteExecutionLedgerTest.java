package com.agentx.platform.core.execution;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WriteExecutionLedgerTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");

    @Test
    void beginOccupiesTheApprovalOnlyOnceAndRecordsNoRawArguments() {
        WriteExecutionLedger ledger = ledger();
        ToolInvocation invocation = invocation("secret order payload");
        ToolApproval approval = approved(invocation);

        Optional<WriteExecutionRecord> first = ledger.begin(approval, invocation);
        Optional<WriteExecutionRecord> second = ledger.begin(approval, invocation);

        assertTrue(first.isPresent());
        assertTrue(second.isEmpty());
        WriteExecutionRecord record = first.get();
        assertEquals(WriteExecutionStatus.EXECUTING, record.status());
        assertEquals(1, record.attemptCount());
        assertEquals(approval.approvalId(), record.idempotencyKey());
        assertEquals("tenant-a", record.tenantId());
        assertEquals("workspace-1", record.workspaceId());
        assertEquals("agent-1", record.agentId());
        assertEquals("alice", record.externalUserId());
        assertEquals(1, ledger.findByApprovalId(approval.approvalId()).orElseThrow().attemptCount());
    }

    @Test
    void beginRequiresAnApprovedApproval() {
        WriteExecutionLedger ledger = ledger();
        ToolInvocation invocation = invocation("payload");
        ToolApproval pending = new ToolApproval(
            "apr_1", "run_1", "call_1", "secret_write", Map.of("secret", "payload"),
            ToolApprovalStatus.PENDING, NOW, null, null, null, null);

        assertThrows(IllegalStateException.class, () -> ledger.begin(pending, invocation));
        assertTrue(ledger.findById("wxe_any").isEmpty());
    }

    @Test
    void successStoresOnlyAReceiptDigest() {
        WriteExecutionLedger ledger = ledger();
        ToolInvocation invocation = invocation("sensitive body");
        WriteExecutionRecord executing = ledger.begin(approved(invocation), invocation).orElseThrow();

        WriteExecutionRecord finished = ledger.finish(
            executing.executionId(), ToolResult.success("business order 9001 with private payload"));

        assertEquals(WriteExecutionStatus.SUCCEEDED, finished.status());
        assertNull(finished.failureClass());
        assertNotNull(finished.receiptDigest());
        assertTrue(finished.receiptDigest().startsWith("sha256:"));
        assertFalse(finished.receiptDigest().contains("9001"));
        assertFalse(finished.receiptDigest().contains("private"));
        assertEquals(1, finished.attemptCount());
        assertNotNull(finished.finishedAt());
    }

    @Test
    void uncertainResultBecomesUnknownOutcomeAndIsNeverAutoRetried() {
        WriteExecutionLedger ledger = ledger();
        ToolInvocation invocation = invocation("sensitive body");
        WriteExecutionRecord executing = ledger.begin(approved(invocation), invocation).orElseThrow();

        WriteExecutionRecord finished = ledger.finish(
            executing.executionId(),
            ToolResult.unknownOutcome(ToolFailureKind.TIMEOUT, "HTTP tool request timed out"));

        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, finished.status());
        assertEquals(ToolFailureKind.TIMEOUT, finished.failureClass());
        assertEquals(1, finished.attemptCount());
        assertTrue(ledger.begin(approved(invocation), invocation).isEmpty());
    }

    @Test
    void definitiveFailureAndThrownToolErrorAreDistinct() {
        WriteExecutionLedger ledger = ledger();
        ToolInvocation invocation = invocation("sensitive body");
        WriteExecutionRecord first = ledger.begin(approved(invocation), invocation).orElseThrow();

        WriteExecutionRecord failed = ledger.finish(
            first.executionId(), ToolResult.failure("HTTP tool returned status 400"));

        assertEquals(WriteExecutionStatus.FAILED, failed.status());
        assertEquals(ToolFailureKind.DEFINITIVE, failed.failureClass());

        WriteExecutionLedger secondLedger = ledger();
        ToolInvocation secondInvocation = invocation("sensitive body");
        WriteExecutionRecord second = secondLedger.begin(
            approved(secondInvocation), secondInvocation).orElseThrow();
        WriteExecutionRecord unknown = secondLedger.finishUnknown(
            second.executionId(), ToolFailureKind.EXECUTION_ERROR, null);

        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, unknown.status());
        assertEquals(ToolFailureKind.EXECUTION_ERROR, unknown.failureClass());
    }

    private static WriteExecutionLedger ledger() {
        return new WriteExecutionLedger(
            new InMemoryWriteExecutionStore(),
            Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static ToolInvocation invocation(String sensitiveArgument) {
        return new ToolInvocation(
            "call_1",
            "secret_write",
            Map.of("private", sensitiveArgument),
            new ToolInvocationContext(
                "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1",
                Set.of("approver")));
    }

    private static ToolApproval approved(ToolInvocation invocation) {
        return new ToolApproval(
            "apr_1",
            invocation.context().runId(),
            invocation.callId(),
            invocation.toolName(),
            invocation.arguments(),
            ToolApprovalStatus.APPROVED,
            NOW,
            NOW,
            "carol",
            null,
            null);
    }
}
