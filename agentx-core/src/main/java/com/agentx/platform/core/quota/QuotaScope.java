package com.agentx.platform.core.quota;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;

import java.util.Objects;

/**
 * Server-resolved principal scope for quota counters. Values never come from a
 * request body or model arguments.
 */
public record QuotaScope(
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId
) {

    public QuotaScope {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(externalUserId, "externalUserId");
    }

    public static QuotaScope of(Principal principal) {
        Objects.requireNonNull(principal, "principal");
        return new QuotaScope(
            principal.tenantId(),
            principal.workspaceId(),
            principal.agentId(),
            principal.externalUserId()
        );
    }

    public static QuotaScope of(AgentRun run) {
        Objects.requireNonNull(run, "run");
        return new QuotaScope(
            run.tenantId(),
            run.workspaceId(),
            run.agentId(),
            run.externalUserId()
        );
    }
}
