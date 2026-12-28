package com.agentx.platform.core.agent;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Server-owned view of connector tools for one tenant/workspace/agent scope.
 * Read-only entries are the only tools an agent draft may bind.
 */
public interface ReadOnlyToolCatalog {

    List<Entry> entries(String tenantId, String workspaceId, String agentId);

    default Set<String> availableReadOnlyNames(
        String tenantId,
        String workspaceId,
        String agentId
    ) {
        Set<String> names = new LinkedHashSet<>();
        for (Entry entry : entries(tenantId, workspaceId, agentId)) {
            if (entry.readOnly()) {
                names.add(entry.name());
            }
        }
        return names;
    }

    static ReadOnlyToolCatalog none() {
        return (tenantId, workspaceId, agentId) -> List.of();
    }

    record Entry(String name, String source, boolean readOnly) {
    }
}
