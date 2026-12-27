package com.agentx.platform.core.audit;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.RunEventTypes;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Scoped read access to connector tool-call audit metadata.
 */
public final class ToolCallAuditService {

    public static final String AUDITOR_ROLE = "auditor";
    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 500;
    public static final int DEFAULT_EXPORT_MAX_ROWS = 1000;
    public static final int MAX_EXPORT_MAX_ROWS = 5000;
    public static final Duration MAX_SUMMARY_WINDOW = Duration.ofDays(31);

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
        ValidatedAudit validated = validate(actor, query);
        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_LIMIT);
        }
        return read(actor, validated, limit);
    }

    /**
     * Admin-only newest-first metadata page across all scopes. The caller has
     * already been authenticated by admin key; filters narrow the global view
     * and limit/cursor keep the same bounds and keyset semantics as
     * {@link #page}.
     */
    public ToolCallAuditPage pageAll(ToolCallAuditQuery query) {
        Objects.requireNonNull(query, "query");
        ToolCallAuditFilter filter = validateSummaryFilter(
            query.runId(),
            query.externalUserId(),
            query.toolName(),
            query.eventType(),
            query.from(),
            query.to()
        );
        ToolCallAuditCursor after = query.cursor() == null
            ? null
            : decodeCursor(query.cursor());
        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_LIMIT);
        }
        return readAll(filter, after, limit);
    }

    /**
     * Bounded export read using the same scope and filter validation as
     * {@link #page}. The query's {@code limit} is ignored; {@code maxRows}
     * bounds the returned metadata rows and a non-null cursor means more rows
     * remain beyond this export page.
     */
    public ToolCallAuditPage export(
        Principal actor,
        ToolCallAuditQuery query,
        Integer requestedMaxRows
    ) {
        ValidatedAudit validated = validate(actor, query);
        int maxRows = requestedMaxRows == null ? DEFAULT_EXPORT_MAX_ROWS : requestedMaxRows;
        if (maxRows < 1 || maxRows > MAX_EXPORT_MAX_ROWS) {
            throw PlatformException.invalid(
                "maxRows must be between 1 and " + MAX_EXPORT_MAX_ROWS);
        }
        return read(actor, validated, maxRows);
    }

    /**
     * Admin-only bounded global export page, using the same filter/cursor
     * validation and row bound as {@link #export}; the query's limit is
     * ignored.
     */
    public ToolCallAuditPage exportAll(
        ToolCallAuditQuery query,
        Integer requestedMaxRows
    ) {
        Objects.requireNonNull(query, "query");
        ToolCallAuditFilter filter = validateSummaryFilter(
            query.runId(),
            query.externalUserId(),
            query.toolName(),
            query.eventType(),
            query.from(),
            query.to()
        );
        ToolCallAuditCursor after = query.cursor() == null
            ? null
            : decodeCursor(query.cursor());
        int maxRows = requestedMaxRows == null ? DEFAULT_EXPORT_MAX_ROWS : requestedMaxRows;
        if (maxRows < 1 || maxRows > MAX_EXPORT_MAX_ROWS) {
            throw PlatformException.invalid(
                "maxRows must be between 1 and " + MAX_EXPORT_MAX_ROWS);
        }
        return readAll(filter, after, maxRows);
    }

    /**
     * Counts matching audit events by event type and tool name without
     * returning event rows or any tool content. The token scope is mandatory
     * and the time window is required and bounded so a summary cannot trigger
     * an unbounded scan.
     */
    public ToolCallAuditSummary summary(Principal actor, ToolCallAuditSummaryQuery query) {
        Objects.requireNonNull(query, "query");
        ToolCallAuditFilter filter = validateFilter(
            actor,
            query.runId(),
            query.externalUserId(),
            query.toolName(),
            query.eventType(),
            query.from(),
            query.to()
        );
        requireSummaryWindow(filter);
        return audit.summarizeToolCalls(
            actor.tenantId(), actor.workspaceId(), actor.agentId(), filter);
    }

    /**
     * Admin-only summary across all scopes. The caller has already been
     * authenticated with the admin key; filters and the required bounded time
     * window are validated here without inventing a tenant scope.
     */
    public ToolCallAuditSummary summaryAll(ToolCallAuditSummaryQuery query) {
        Objects.requireNonNull(query, "query");
        ToolCallAuditFilter filter = validateSummaryFilter(
            query.runId(),
            query.externalUserId(),
            query.toolName(),
            query.eventType(),
            query.from(),
            query.to()
        );
        requireSummaryWindow(filter);
        return audit.summarizeAllToolCalls(filter);
    }

    /**
     * Admin-only UTC-aligned non-empty time buckets of safe audit metadata.
     * The bounded window, filters and scan reuse the global audit list and
     * summary validation; only counts/tool names are returned.
     */
    public ToolCallAuditTimeline timelineAll(
        ToolCallAuditSummaryQuery query,
        String requestedBucket
    ) {
        Objects.requireNonNull(query, "query");
        ToolCallAuditFilter filter = validateSummaryFilter(
            query.runId(),
            query.externalUserId(),
            query.toolName(),
            query.eventType(),
            query.from(),
            query.to()
        );
        requireSummaryWindow(filter);
        String bucket = requestedBucket == null || requestedBucket.isBlank()
            ? "hour"
            : requestedBucket.strip().toLowerCase(Locale.ROOT);
        if (!bucket.equals("hour") && !bucket.equals("day")) {
            throw PlatformException.invalid("bucket must be hour or day");
        }
        long bucketMillis = bucket.equals("hour") ? 3_600_000L : 86_400_000L;
        Map<Long, ToolCallAuditSummaryAccumulator> buckets = new TreeMap<>();
        ToolCallAuditCursor after = null;
        while (true) {
            List<ToolCallAudit> rows = audit.findToolCallsAll(filter, after, 500);
            for (ToolCallAudit row : rows) {
                long bucketStart = Math.floorDiv(
                    row.occurredAt().toEpochMilli(), bucketMillis) * bucketMillis;
                buckets.computeIfAbsent(bucketStart,
                    ignored -> new ToolCallAuditSummaryAccumulator())
                    .add(row.eventType(), row.toolName());
            }
            if (rows.size() < 500) {
                break;
            }
            ToolCallAudit last = rows.get(rows.size() - 1);
            after = new ToolCallAuditCursor(last.occurredAt(), last.sequence(), last.runId());
        }
        List<ToolCallAuditBucket> result = new ArrayList<>(buckets.size());
        for (Map.Entry<Long, ToolCallAuditSummaryAccumulator> entry : buckets.entrySet()) {
            result.add(new ToolCallAuditBucket(
                Instant.ofEpochMilli(entry.getKey()),
                entry.getValue().finish()));
        }
        return new ToolCallAuditTimeline(filter.from(), filter.to(), bucket, result);
    }

    private static void requireSummaryWindow(ToolCallAuditFilter filter) {
        if (filter.from() == null || filter.to() == null) {
            throw PlatformException.invalid(
                "from and to are required for tool-call summary");
        }
        if (Duration.between(filter.from(), filter.to()).compareTo(MAX_SUMMARY_WINDOW) > 0) {
            throw PlatformException.invalid(
                "tool-call summary time window must not exceed 31 days");
        }
    }

    private ValidatedAudit validate(Principal actor, ToolCallAuditQuery query) {
        Objects.requireNonNull(query, "query");
        ToolCallAuditFilter filter = validateFilter(
            actor,
            query.runId(),
            query.externalUserId(),
            query.toolName(),
            query.eventType(),
            query.from(),
            query.to()
        );
        ToolCallAuditCursor after = query.cursor() == null
            ? null
            : decodeCursor(query.cursor());
        return new ValidatedAudit(filter, after);
    }

    private ToolCallAuditFilter validateFilter(
        Principal actor,
        String runId,
        String externalUserId,
        String toolName,
        String eventType,
        Instant from,
        Instant to
    ) {
        Objects.requireNonNull(actor, "actor");
        if (!actor.roles().contains(AUDITOR_ROLE)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN, "The auditor role is required");
        }
        return validateSummaryFilter(runId, externalUserId, toolName, eventType, from, to);
    }

    private static ToolCallAuditFilter validateSummaryFilter(
        String runId,
        String externalUserId,
        String toolName,
        String eventType,
        Instant from,
        Instant to
    ) {
        if (eventType != null && !TOOL_EVENT_TYPES.contains(eventType)) {
            throw PlatformException.invalid(
                "eventType must be one of tool.call.started, tool.call.completed, tool.call.failed");
        }
        requireBounded("runId", runId, MAX_RUN_ID_LENGTH);
        requireBounded("externalUserId", externalUserId, MAX_EXTERNAL_USER_ID_LENGTH);
        requireBounded("toolName", toolName, MAX_TOOL_NAME_LENGTH);
        if (from != null && to != null && from.isAfter(to)) {
            throw PlatformException.invalid("from must not be after to");
        }
        requireMillisecondRange(from, to);
        return new ToolCallAuditFilter(runId, externalUserId, toolName, eventType, from, to);
    }

    private ToolCallAuditPage read(
        Principal actor,
        ValidatedAudit validated,
        int maximum
    ) {
        List<ToolCallAudit> rows = audit.findToolCalls(
            actor.tenantId(),
            actor.workspaceId(),
            actor.agentId(),
            validated.filter(),
            validated.after(),
            maximum + 1
        );
        if (rows.size() <= maximum) {
            return new ToolCallAuditPage(rows, null);
        }
        List<ToolCallAudit> items = List.copyOf(rows.subList(0, maximum));
        ToolCallAudit last = items.get(items.size() - 1);
        String nextCursor = new ToolCallAuditCursor(
            last.occurredAt(), last.sequence(), last.runId()).encode();
        return new ToolCallAuditPage(items, nextCursor);
    }

    private ToolCallAuditPage readAll(
        ToolCallAuditFilter filter,
        ToolCallAuditCursor after,
        int maximum
    ) {
        List<ToolCallAudit> rows = audit.findToolCallsAll(filter, after, maximum + 1);
        if (rows.size() <= maximum) {
            return new ToolCallAuditPage(rows, null);
        }
        List<ToolCallAudit> items = List.copyOf(rows.subList(0, maximum));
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

    private record ValidatedAudit(ToolCallAuditFilter filter, ToolCallAuditCursor after) {
    }
}
