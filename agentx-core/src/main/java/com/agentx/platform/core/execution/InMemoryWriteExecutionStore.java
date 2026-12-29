package com.agentx.platform.core.execution;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.tool.ToolFailureKind;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Thread-safe in-memory ledger used by tests and the default runtime wiring.
 * Production wiring uses the JDBC implementation.
 */
public final class InMemoryWriteExecutionStore implements WriteExecutionStore {

    private final Object lock = new Object();
    private final Map<String, WriteExecutionRecord> byId = new LinkedHashMap<>();
    private final Map<String, String> idByApproval = new LinkedHashMap<>();

    @Override
    public void createPending(WriteExecutionRecord record, Instant now) {
        Objects.requireNonNull(record, "record");
        if (record.status() != WriteExecutionStatus.PENDING_EXECUTION) {
            throw new IllegalArgumentException("A new write execution must be PENDING_EXECUTION");
        }
        synchronized (lock) {
            if (byId.containsKey(record.executionId())
                || idByApproval.containsKey(record.approvalId())) {
                throw conflict("Write execution already exists for this approval");
            }
            byId.put(record.executionId(), record);
            idByApproval.put(record.approvalId(), record.executionId());
        }
    }

    @Override
    public boolean begin(WriteExecutionRecord pending, Instant startedAt) {
        synchronized (lock) {
            if (idByApproval.containsKey(pending.approvalId())) {
                return false;
            }
            createPending(pending, startedAt);
            return claimForExecution(pending.executionId(), startedAt);
        }
    }

    @Override
    public boolean claimForExecution(String executionId, Instant startedAt) {
        synchronized (lock) {
            WriteExecutionRecord current = byId.get(executionId);
            if (current == null) {
                return false;
            }
            if (!current.status().canTransitionTo(WriteExecutionStatus.EXECUTING)) {
                return false;
            }
            byId.put(executionId, current.claimed(startedAt));
            return true;
        }
    }

    @Override
    public WriteExecutionRecord finish(
        String executionId,
        WriteExecutionStatus terminal,
        String receiptDigest,
        ToolFailureKind failureClass,
        Instant finishedAt
    ) {
        synchronized (lock) {
            WriteExecutionRecord current = require(executionId);
            if (current.status() != WriteExecutionStatus.EXECUTING) {
                return current;
            }
            if (terminal != WriteExecutionStatus.SUCCEEDED
                && terminal != WriteExecutionStatus.FAILED
                && terminal != WriteExecutionStatus.UNKNOWN_OUTCOME) {
                throw new IllegalArgumentException("Invalid terminal execution status: " + terminal);
            }
            WriteExecutionRecord next = current.finished(
                terminal, receiptDigest, failureClass, finishedAt);
            byId.put(executionId, next);
            return next;
        }
    }

    @Override
    public WriteExecutionRecord resolve(
        String executionId,
        WriteExecutionStatus resolution,
        String resolvedBy,
        String resolutionNote,
        Instant resolvedAt
    ) {
        if (resolution != WriteExecutionStatus.RESOLVED_SUCCEEDED
            && resolution != WriteExecutionStatus.RESOLVED_FAILED) {
            throw new IllegalArgumentException("Invalid resolution status: " + resolution);
        }
        synchronized (lock) {
            WriteExecutionRecord current = require(executionId);
            if (current.status() != WriteExecutionStatus.UNKNOWN_OUTCOME) {
                return current;
            }
            WriteExecutionRecord next = current.resolved(
                resolution, resolvedBy, resolutionNote, resolvedAt);
            byId.put(executionId, next);
            return next;
        }
    }

    @Override
    public Optional<WriteExecutionRecord> findById(String executionId) {
        synchronized (lock) {
            return Optional.ofNullable(byId.get(executionId));
        }
    }

    @Override
    public Optional<WriteExecutionRecord> findByApprovalId(String approvalId) {
        synchronized (lock) {
            String executionId = idByApproval.get(approvalId);
            return executionId == null
                ? Optional.empty()
                : Optional.ofNullable(byId.get(executionId));
        }
    }

    @Override
    public List<WriteExecutionRecord> findByRun(String runId) {
        synchronized (lock) {
            return byId.values().stream()
                .filter(record -> record.runId().equals(runId))
                .sorted(Comparator.comparing(WriteExecutionRecord::createdAt)
                    .thenComparing(WriteExecutionRecord::executionId))
                .toList();
        }
    }

    @Override
    public List<WriteExecutionRecord> findForScope(
        String tenantId,
        String workspaceId,
        String agentId,
        WriteExecutionStatus status,
        String toolName,
        String runId,
        WriteExecutionCursor before,
        int limit
    ) {
        synchronized (lock) {
            return byId.values().stream()
                .filter(record -> record.tenantId().equals(tenantId))
                .filter(record -> record.workspaceId().equals(workspaceId))
                .filter(record -> record.agentId().equals(agentId))
                .filter(record -> status == null || record.status() == status)
                .filter(record -> toolName == null || record.toolName().equals(toolName))
                .filter(record -> runId == null || record.runId().equals(runId))
                .filter(record -> before == null
                    || record.createdAt().isBefore(before.createdAt())
                    || (record.createdAt().equals(before.createdAt())
                        && record.executionId().compareTo(before.executionId()) < 0))
                .sorted(Comparator.comparing(WriteExecutionRecord::createdAt)
                    .thenComparing(WriteExecutionRecord::executionId).reversed())
                .limit(limit)
                .toList();
        }
    }

    private WriteExecutionRecord require(String executionId) {
        WriteExecutionRecord record = byId.get(executionId);
        if (record == null) {
            throw PlatformException.notFound("Write execution not found");
        }
        return record;
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
