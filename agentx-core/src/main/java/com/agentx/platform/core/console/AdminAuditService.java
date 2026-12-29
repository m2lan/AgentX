package com.agentx.platform.core.console;

import com.agentx.platform.core.error.PlatformException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Application service for console management-operation audit records. It accepts
 * only identifiers and fixed action/result codes; callers must never pass
 * prompts, passwords, tokens, tool arguments or request bodies.
 */
public final class AdminAuditService {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;
    private static final int MAX_CURSOR_LENGTH = 512;
    private static final AtomicLong ID_SEQUENCE = new AtomicLong();

    private final AdminAuditStore store;
    private final Clock clock;

    public AdminAuditService(AdminAuditStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public void record(
        String username,
        String tenantId,
        String workspaceId,
        Set<String> roles,
        String action,
        String targetType,
        String targetId,
        String result
    ) {
        Instant now = clock.instant();
        store.append(new AdminAuditEntry(
            auditId(now),
            requireText("username", username, 128),
            requireText("tenantId", tenantId, 128),
            requireText("workspaceId", workspaceId, 128),
            roles,
            requireText("action", action, 80),
            requireText("targetType", targetType, 80),
            requireText("targetId", targetId, 160),
            requireText("result", result, 32),
            now));
    }

    public AdminAuditPage list(
        String tenantId,
        String workspaceId,
        Integer requestedLimit,
        String cursor
    ) {
        int limit = requestedLimit == null ? DEFAULT_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_LIMIT) {
            throw PlatformException.invalid("limit must be between 1 and " + MAX_LIMIT);
        }
        AdminAuditCursor before = null;
        if (cursor != null) {
            if (cursor.length() > MAX_CURSOR_LENGTH) {
                throw PlatformException.invalid("cursor is invalid");
            }
            try {
                before = AdminAuditCursor.decode(cursor);
            } catch (IllegalArgumentException exception) {
                throw PlatformException.invalid("cursor is invalid");
            }
        }
        List<AdminAuditEntry> rows = store.findForScope(
            tenantId,
            workspaceId,
            before == null ? null : before.occurredAt(),
            before == null ? null : before.auditId(),
            limit + 1);
        if (rows.size() <= limit) {
            return new AdminAuditPage(rows, null);
        }
        List<AdminAuditEntry> items = List.copyOf(rows.subList(0, limit));
        AdminAuditEntry last = items.get(items.size() - 1);
        return new AdminAuditPage(
            items,
            new AdminAuditCursor(last.occurredAt(), last.auditId()).encode());
    }

    private static String requireText(String name, String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(
                name + " must be between 1 and " + maxLength + " characters");
        }
        return value;
    }

    /**
     * Time+sequence-sortable identifier so keyset ordering (occurred_at DESC,
     * audit_id DESC) also reflects append order for events written within the
     * same millisecond. The suffix keeps identifiers unique across instances.
     */
    static String auditId(Instant occurredAt) {
        long sequence = ID_SEQUENCE.incrementAndGet() & 0xFFFFFFL;
        return "aud_" + String.format(Locale.ROOT, "%013d%06x", occurredAt.toEpochMilli(), sequence)
            + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
