package com.agentx.platform.core.execution;

import com.agentx.platform.core.approval.ApprovalAccessPolicy;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;

import java.time.Clock;
import java.util.Locale;
import java.util.Objects;

/**
 * Read and reconciliation operations over the write-execution ledger.
 *
 * <p>Listing is available to scoped {@code approver} and {@code auditor}
 * principals. Manual resolution is available only to a scoped {@code approver}
 * and never calls the write tool again. Under independent approval the
 * original requester cannot resolve their own execution.</p>
 */
public final class WriteExecutionService {

    public static final String APPROVER_ROLE = "approver";
    public static final String AUDITOR_ROLE = "auditor";
    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    private static final int MAX_FILTER_LENGTH = 128;
    private static final int MAX_RUN_ID_LENGTH = 80;
    private static final int MAX_CURSOR_LENGTH = 512;

    private final WriteExecutionStore executions;
    private final ApprovalAccessPolicy accessPolicy;
    private final Clock clock;

    public WriteExecutionService(
        WriteExecutionStore executions,
        ApprovalAccessPolicy accessPolicy,
        Clock clock
    ) {
        this.executions = Objects.requireNonNull(executions, "executions");
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Parses a public status filter and returns a stable validation error for
     * unknown values.
     */
    public static WriteExecutionStatus parseStatus(String value) {
        if (value == null) {
            return null;
        }
        try {
            return WriteExecutionStatus.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw PlatformException.invalid(
                "status must be one of pending_execution, executing, succeeded, failed, "
                    + "unknown_outcome, resolved_succeeded, resolved_failed");
        }
    }

    public WriteExecutionPage list(Principal actor, WriteExecutionQuery query) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        requireReadableRole(actor);
        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw PlatformException.invalid("limit must be between 1 and " + MAX_LIMIT);
        }
        String toolName = normalizeFilter("toolName", query.toolName(), MAX_FILTER_LENGTH);
        String runId = normalizeFilter("runId", query.runId(), MAX_RUN_ID_LENGTH);
        WriteExecutionCursor before = query.cursor() == null
            ? null
            : decodeCursor(query.cursor());
        var rows = executions.findForScope(
            actor.tenantId(),
            actor.workspaceId(),
            actor.agentId(),
            query.status(),
            toolName,
            runId,
            before,
            limit + 1);
        if (rows.size() <= limit) {
            return new WriteExecutionPage(rows, null);
        }
        var items = rows.subList(0, limit);
        WriteExecutionRecord last = items.get(items.size() - 1);
        String next = new WriteExecutionCursor(
            last.createdAt(), last.executionId()).encode();
        return new WriteExecutionPage(items, next);
    }

    public WriteExecutionRecord get(Principal actor, String executionId) {
        Objects.requireNonNull(actor, "actor");
        requireReadableRole(actor);
        return requireScoped(actor, executionId);
    }

    /**
     * Records a human conclusion for an UNKNOWN_OUTCOME execution. It changes
     * only the ledger conclusion/audit fields and never invokes a write tool.
     */
    public WriteExecutionRecord resolve(
        Principal actor,
        String executionId,
        String outcome,
        String note
    ) {
        Objects.requireNonNull(actor, "actor");
        if (!actor.roles().contains(APPROVER_ROLE)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN,
                "The approver role is required to resolve an execution");
        }
        WriteExecutionRecord current = requireScoped(actor, executionId);
        if (accessPolicy.requireIndependentApprover()
            && actor.externalUserId().equals(current.externalUserId())) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN,
                "An independent approver is required to resolve this execution");
        }
        WriteExecutionStatus target = parseResolution(outcome);
        String normalizedNote = normalizeNote(note);

        if (current.status().resolved()) {
            if (current.status() == target) {
                return current;
            }
            throw conflict("Execution was already resolved with the opposite conclusion");
        }
        if (current.status() != WriteExecutionStatus.UNKNOWN_OUTCOME) {
            throw conflict("Only UNKNOWN_OUTCOME executions can be resolved");
        }
        WriteExecutionRecord updated = executions.resolve(
            current.executionId(),
            target,
            actor.externalUserId(),
            normalizedNote,
            clock.instant());
        if (updated.status() == target) {
            return updated;
        }
        if (updated.status().resolved()) {
            throw conflict("Execution was already resolved with the opposite conclusion");
        }
        throw conflict("Only UNKNOWN_OUTCOME executions can be resolved");
    }

    private static WriteExecutionStatus parseResolution(String outcome) {
        if (outcome == null) {
            throw PlatformException.invalid("outcome must be succeeded or failed");
        }
        return switch (outcome.strip().toLowerCase(Locale.ROOT)) {
            case "succeeded" -> WriteExecutionStatus.RESOLVED_SUCCEEDED;
            case "failed" -> WriteExecutionStatus.RESOLVED_FAILED;
            default -> throw PlatformException.invalid("outcome must be succeeded or failed");
        };
    }

    private static String normalizeNote(String note) {
        if (note == null || note.isBlank()) {
            throw PlatformException.invalid("note must not be blank");
        }
        String normalized = note.strip();
        if (normalized.length() > WriteExecutionRecord.MAX_NOTE_LENGTH) {
            throw PlatformException.invalid(
                "note must be at most " + WriteExecutionRecord.MAX_NOTE_LENGTH + " characters");
        }
        return normalized;
    }

    private WriteExecutionRecord requireScoped(Principal actor, String executionId) {
        if (executionId == null || executionId.isBlank()) {
            throw PlatformException.notFound("Write execution not found");
        }
        WriteExecutionRecord record = executions.findById(executionId)
            .orElseThrow(() -> PlatformException.notFound("Write execution not found"));
        if (!record.tenantId().equals(actor.tenantId())
            || !record.workspaceId().equals(actor.workspaceId())
            || !record.agentId().equals(actor.agentId())) {
            throw PlatformException.notFound("Write execution not found");
        }
        return record;
    }

    private static void requireReadableRole(Principal actor) {
        if (!actor.roles().contains(APPROVER_ROLE)
            && !actor.roles().contains(AUDITOR_ROLE)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN,
                "The approver or auditor role is required");
        }
    }

    private static String normalizeFilter(String name, String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip();
        if (normalized.isEmpty() || normalized.length() > maxLength) {
            throw PlatformException.invalid(
                name + " must be between 1 and " + maxLength + " characters");
        }
        return normalized;
    }

    private static WriteExecutionCursor decodeCursor(String cursor) {
        if (cursor.length() > MAX_CURSOR_LENGTH) {
            throw PlatformException.invalid("cursor is invalid");
        }
        try {
            return WriteExecutionCursor.decode(cursor);
        } catch (IllegalArgumentException exception) {
            throw PlatformException.invalid("cursor is invalid");
        }
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
