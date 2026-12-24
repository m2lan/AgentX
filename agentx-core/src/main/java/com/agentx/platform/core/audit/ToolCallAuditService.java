package com.agentx.platform.core.audit;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.RunEventTypes;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Scoped read access to connector tool-call audit metadata.
 */
public final class ToolCallAuditService {

    public static final String AUDITOR_ROLE = "auditor";
    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 500;

    private static final Set<String> TOOL_EVENT_TYPES = Set.of(
        RunEventTypes.TOOL_CALL_STARTED,
        RunEventTypes.TOOL_CALL_COMPLETED,
        RunEventTypes.TOOL_CALL_FAILED
    );
    private static final int MAX_RUN_ID_LENGTH = 80;
    private static final int MAX_EXTERNAL_USER_ID_LENGTH = 128;
    private static final int MAX_TOOL_NAME_LENGTH = 128;
    private static final int MAX_CURSOR_LENGTH = 512;

    private final AuditStore audit;

    public ToolCallAuditService(AuditStore audit) {
        this.audit = Objects.requireNonNull(audit, "audit");
    }

    public List<ToolCallAudit> list(Principal actor, Integer requestedLimit) {
        return page(actor, ToolCallAuditQuery.firstPage(requestedLimit)).items();
    }

    public ToolCallAuditPage page(Principal actor, ToolCallAuditQuery query) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        if (!actor.roles().contains(AUDITOR_ROLE)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN, "The auditor role is required");
        }
        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_LIMIT);
        }
        if (query.eventType() != null && !TOOL_EVENT_TYPES.contains(query.eventType())) {
            throw PlatformException.invalid(
                "eventType must be one of tool.call.started, tool.call.completed, tool.call.failed");
        }
        requireBounded("runId", query.runId(), MAX_RUN_ID_LENGTH);
        requireBounded("externalUserId", query.externalUserId(), MAX_EXTERNAL_USER_ID_LENGTH);
        requireBounded("toolName", query.toolName(), MAX_TOOL_NAME_LENGTH);
        Instant from = query.from();
        Instant to = query.to();
        if (from != null && to != null && from.isAfter(to)) {
            throw PlatformException.invalid("from must not be after to");
        }
        requireMillisecondRange(from, to);
        ToolCallAuditCursor after = query.cursor() == null
            ? null
            : decodeCursor(query.cursor());
        ToolCallAuditFilter filter = new ToolCallAuditFilter(
            query.runId(),
            query.externalUserId(),
            query.toolName(),
            query.eventType(),
            from,
            to
        );
        List<ToolCallAudit> rows = audit.findToolCalls(
            actor.tenantId(),
            actor.workspaceId(),
            actor.agentId(),
            filter,
            after,
            limit + 1
        );
        if (rows.size() <= limit) {
            return new ToolCallAuditPage(rows, null);
        }
        List<ToolCallAudit> items = List.copyOf(rows.subList(0, limit));
        ToolCallAudit last = items.get(items.size() - 1);
        String nextCursor = new ToolCallAuditCursor(
            last.occurredAt(), last.sequence(), last.runId()).encode();
        return new ToolCallAuditPage(items, nextCursor);
    }

    private static ToolCallAuditCursor decodeCursor(String cursor) {
        if (cursor.length() > MAX_CURSOR_LENGTH) {
            throw PlatformException.invalid("cursor is invalid");
        }
        try {
            return ToolCallAuditCursor.decode(cursor);
        } catch (IllegalArgumentException exception) {
            throw PlatformException.invalid("cursor is invalid");
        }
    }

    private static void requireMillisecondRange(Instant from, Instant to) {
        try {
            if (from != null) {
                from.toEpochMilli();
            }
            if (to != null) {
                to.toEpochMilli();
            }
        } catch (ArithmeticException exception) {
            throw PlatformException.invalid(
                "from and to must be representable at millisecond precision");
        }
    }

    private static void requireBounded(String name, String value, int maxLength) {
        if (value != null && (value.isBlank() || value.length() > maxLength)) {
            throw PlatformException.invalid(
                name + " must be between 1 and " + maxLength + " characters");
        }
    }
}
