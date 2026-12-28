package com.agentx.platform.core.agent;

import com.agentx.platform.core.runtime.AgentRunConfiguration;

import java.util.Optional;

/**
 * Run-facing lookup of managed agent configuration. Unmanaged agents keep the
 * host's global configuration; a managed agent without a published version
 * must fail closed instead of falling back to that global configuration.
 */
@FunctionalInterface
public interface AgentCatalog {

    /**
     * Resolves the published configuration for a new run. Returns empty only
     * when this tenant/workspace/agent has no managed definition. A managed
     * but unpublished agent throws a CONFLICT platform exception.
     */
    Optional<AgentRunConfiguration> resolveForStart(
        String tenantId,
        String workspaceId,
        String agentId
    );

    /**
     * Loads one immutable published version for a run that pinned it. Returns
     * empty when the record cannot be found; the caller must fail such a run
     * rather than execute with a different configuration.
     */
    default Optional<AgentRunConfiguration> findVersion(
        String tenantId,
        String workspaceId,
        String agentId,
        long version
    ) {
        return Optional.empty();
    }

    static AgentCatalog unmanaged() {
        return (tenantId, workspaceId, agentId) -> Optional.empty();
    }
}
