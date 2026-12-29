package com.agentx.platform.core.execution;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WriteExecutionStatusTest {

    @Test
    void allowsOnlyTheDocumentedStateTransitions() {
        Map<WriteExecutionStatus, Set<WriteExecutionStatus>> expected = Map.of(
            WriteExecutionStatus.PENDING_EXECUTION,
            EnumSet.of(WriteExecutionStatus.EXECUTING),
            WriteExecutionStatus.EXECUTING,
            EnumSet.of(
                WriteExecutionStatus.SUCCEEDED,
                WriteExecutionStatus.FAILED,
                WriteExecutionStatus.UNKNOWN_OUTCOME),
            WriteExecutionStatus.UNKNOWN_OUTCOME,
            EnumSet.of(
                WriteExecutionStatus.RESOLVED_SUCCEEDED,
                WriteExecutionStatus.RESOLVED_FAILED)
        );
        for (WriteExecutionStatus from : WriteExecutionStatus.values()) {
            for (WriteExecutionStatus to : WriteExecutionStatus.values()) {
                boolean allowed = expected.getOrDefault(from, Set.of()).contains(to);
                assertEquals(allowed, from.canTransitionTo(to), from + " -> " + to);
            }
        }
    }

    @Test
    void unknownOutcomeCanNeverReturnToExecuting() {
        assertFalse(WriteExecutionStatus.UNKNOWN_OUTCOME.canTransitionTo(
            WriteExecutionStatus.EXECUTING));
        assertFalse(WriteExecutionStatus.UNKNOWN_OUTCOME.canTransitionTo(
            WriteExecutionStatus.PENDING_EXECUTION));
        assertTrue(WriteExecutionStatus.UNKNOWN_OUTCOME.canTransitionTo(
            WriteExecutionStatus.RESOLVED_SUCCEEDED));
        assertTrue(WriteExecutionStatus.UNKNOWN_OUTCOME.canTransitionTo(
            WriteExecutionStatus.RESOLVED_FAILED));
    }

    @Test
    void immutableRecordRejectsRetryAfterUnknownAndDoubleResolution() {
        Instant now = Instant.parse("2026-12-29T00:00:00Z");
        WriteExecutionRecord pending = WriteExecutionRecord.pending(
            "wxe_1", "apr_1", "run_1", "call_1", "create_refund",
            "tenant-a", "workspace-1", "agent-1", "alice", now);
        assertEquals(0, pending.attemptCount());
        assertEquals("apr_1", pending.idempotencyKey());

        WriteExecutionRecord executing = pending.claimed(now.plusSeconds(1));
        assertEquals(1, executing.attemptCount());
        WriteExecutionRecord unknown = executing.finished(
            WriteExecutionStatus.UNKNOWN_OUTCOME, null,
            com.agentx.platform.core.tool.ToolFailureKind.TIMEOUT, now.plusSeconds(2));
        assertThrows(IllegalStateException.class, () -> unknown.claimed(now.plusSeconds(3)));
        assertThrows(IllegalStateException.class, () -> unknown.finished(
            WriteExecutionStatus.FAILED, null,
            com.agentx.platform.core.tool.ToolFailureKind.DEFINITIVE, now.plusSeconds(3)));

        WriteExecutionRecord resolved = unknown.resolved(
            WriteExecutionStatus.RESOLVED_SUCCEEDED, "carol", "verified upstream order",
            now.plusSeconds(4));
        assertEquals("carol", resolved.resolvedBy());
        assertEquals(now.plusSeconds(4), resolved.resolvedAt());
        assertThrows(IllegalStateException.class, () -> resolved.resolved(
            WriteExecutionStatus.RESOLVED_FAILED, "dave", "second conclusion",
            now.plusSeconds(5)));
    }
}
