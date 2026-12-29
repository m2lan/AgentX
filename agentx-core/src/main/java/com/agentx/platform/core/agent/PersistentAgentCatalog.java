package com.agentx.platform.core.agent;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.runtime.AgentRunConfiguration;

import java.util.Objects;
import java.util.Optional;

/**
 * Agent catalog backed by the definition store. A managed agent without a
 * published version fails closed; an unmanaged agent has no definition and
 * keeps the legacy global configuration.
 */
public final class PersistentAgentCatalog implements AgentCatalog {

    private final AgentDefinitionStore store;

    public PersistentAgentCatalog(AgentDefinitionStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    @Override
    public Optional<AgentRunConfiguration> resolveForStart(
        String tenantId,
        String workspaceId,
        String agentId
    ) {
        Optional<AgentRecord> record = store.find(tenantId, workspaceId, agentId);
        if (record.isEmpty()) {
            return Optional.empty();
        }
        AgentRecord definition = record.get();
        if (definition.archived()) {
            throw new PlatformException(
                PlatformException.Code.CONFLICT,
                "Agent is archived");
        }
        if (definition.publishedVersion() == null) {
            throw new PlatformException(
                PlatformException.Code.CONFLICT,
                "Agent is not published");
        }
        return store.findVersion(
                tenantId, workspaceId, agentId, definition.publishedVersion())
            .map(AgentVersion::runConfiguration)
            .or(() -> {
                throw PlatformException.internal("Agent configuration is not available", null);
            });
    }

    @Override
    public Optional<AgentRunConfiguration> findVersion(
        String tenantId,
        String workspaceId,
        String agentId,
        long version
    ) {
        return store.findVersion(tenantId, workspaceId, agentId, version)
            .map(AgentVersion::runConfiguration);
    }
}
