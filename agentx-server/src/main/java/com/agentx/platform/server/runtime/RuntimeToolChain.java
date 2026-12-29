package com.agentx.platform.server.runtime;

import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.policy.PolicyEnforcedReadOnlyToolProvider;
import com.agentx.platform.core.policy.PolicyEnforcedWriteToolProvider;
import com.agentx.platform.knowledge.search.KnowledgeSearchToolProvider;
import com.agentx.platform.core.tool.ManagedAgentReadOnlyTools;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;

import java.util.List;

/**
 * Same connector → policy → published-binding ordering used by the AgentScope
 * adapter, exposed for deterministic acceptance runtimes. Write tools stay
 * approval-gated and are never reachable through the read-only chain.
 */
public final class RuntimeToolChain {

    private final ReadOnlyToolProvider readOnly;
    private final WriteToolProvider writeTools;

    public RuntimeToolChain(
        List<ReadOnlyToolProvider> readOnlyProviders,
        List<WriteToolProvider> writeProviders,
        ConnectorAccessPolicy accessPolicy
    ) {
        this(readOnlyProviders, writeProviders, accessPolicy, null);
    }

    public RuntimeToolChain(
        List<ReadOnlyToolProvider> readOnlyProviders,
        List<WriteToolProvider> writeProviders,
        ConnectorAccessPolicy accessPolicy,
        KnowledgeSearchToolProvider knowledgeProvider
    ) {
        ReadOnlyToolProvider hostTools = ManagedAgentReadOnlyTools.enforce(
            PolicyEnforcedReadOnlyToolProvider.enforce(
                combineReadOnly(readOnlyProviders), accessPolicy));
        if (knowledgeProvider == null) {
            this.readOnly = hostTools;
        } else {
            ReadOnlyToolProvider knowledge =
                PolicyEnforcedReadOnlyToolProvider.enforce(knowledgeProvider, accessPolicy);
            this.readOnly = request -> {
                List<ReadOnlyTool> tools = new java.util.ArrayList<>(hostTools.toolsFor(request));
                tools.addAll(knowledge.toolsFor(request));
                return tools;
            };
        }
        this.writeTools = PolicyEnforcedWriteToolProvider.enforce(
            combineWrite(writeProviders), accessPolicy);
    }

    public ReadOnlyToolProvider readOnly() {
        return readOnly;
    }

    public WriteToolProvider writeTools() {
        return writeTools;
    }

    private static ReadOnlyToolProvider combineReadOnly(
        List<ReadOnlyToolProvider> providers
    ) {
        if (providers == null || providers.isEmpty()) {
            return ReadOnlyToolProvider.none();
        }
        if (providers.size() == 1) {
            return providers.get(0);
        }
        return request -> providers.stream()
            .flatMap(provider -> provider.toolsFor(request).stream())
            .toList();
    }

    private static WriteToolProvider combineWrite(List<WriteToolProvider> providers) {
        if (providers == null || providers.isEmpty()) {
            return WriteToolProvider.none();
        }
        if (providers.size() == 1) {
            return providers.get(0);
        }
        return request -> providers.stream()
            .flatMap(provider -> provider.toolsFor(request).stream())
            .toList();
    }
}
