package com.agentx.platform.core.audit;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;

import java.util.List;
import java.util.Objects;

/**
 * Scoped read access to connector tool-call audit metadata.
 */
public final class ToolCallAuditService {

    public static final String AUDITOR_ROLE = "auditor";
    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 500;

    private final AuditStore audit;

    public ToolCallAuditService(AuditStore audit) {
        this.audit = Objects.requireNonNull(audit, "audit");
    }

    public List<ToolCallAudit> list(Principal actor, Integer requestedLimit) {
        Objects.requireNonNull(actor, "actor");
        if (!actor.roles().contains(AUDITOR_ROLE)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN, "The auditor role is required");
        }
        int limit = requestedLimit == null ? DEFAULT_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_LIMIT);
        }
        return audit.findToolCalls(
            actor.tenantId(), actor.workspaceId(), actor.agentId(), limit);
    }
}
