package com.agentx.platform.core.audit;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;

import java.util.List;
import java.util.Objects;

/**
 * Bounded forward reader used by the internal SIEM scheduler. The principal
 * scope is mandatory and the persisted cursor is only a keyset position, not
 * an authorization credential.
 */
public final class ToolCallAuditForwardService {

    private final ToolCallAuditForwardStore audit;

    public ToolCallAuditForwardService(ToolCallAuditForwardStore audit) {
        this.audit = Objects.requireNonNull(audit, "audit");
    }

    public List<ToolCallAudit> page(Principal actor, String cursorToken, int maxRows) {
        Objects.requireNonNull(actor, "actor");
        if (!actor.roles().contains(ToolCallAuditService.AUDITOR_ROLE)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN, "The auditor role is required");
        }
        if (maxRows < 1 || maxRows > ToolCallAuditService.MAX_EXPORT_MAX_ROWS) {
            throw PlatformException.invalid(
                "maxRows must be between 1 and " + ToolCallAuditService.MAX_EXPORT_MAX_ROWS);
        }
        ToolCallAuditCursor after = cursorToken == null || cursorToken.isBlank()
            ? null
            : ToolCallAuditCursor.decode(cursorToken);
        return audit.findToolCallsAscending(
            actor.tenantId(), actor.workspaceId(), actor.agentId(), after, maxRows);
    }

    public static String cursorOf(ToolCallAudit audit) {
        Objects.requireNonNull(audit, "audit");
        return new ToolCallAuditCursor(
            audit.occurredAt(), audit.sequence(), audit.runId()).encode();
    }
}
