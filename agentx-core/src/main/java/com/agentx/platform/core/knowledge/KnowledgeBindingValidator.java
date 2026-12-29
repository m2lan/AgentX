package com.agentx.platform.core.knowledge;

import com.agentx.platform.core.error.PlatformException;

import java.util.List;

/**
 * Boundary used by Agent publishing to verify knowledge-base bindings.
 */
@FunctionalInterface
public interface KnowledgeBindingValidator {

    /**
     * Validates bindings at publish time. Missing, cross-scope, duplicate or
     * archived bases fail with a safe 400 response.
     */
    List<String> requireBindable(
        String tenantId,
        String workspaceId,
        List<String> kbIds
    );

    /**
     * Validates a newly assigned draft binding. Archiving a base prevents a new
     * binding with a 409 conflict; publishing still uses the bindable check.
     */
    default List<String> requireAssignable(
        String tenantId,
        String workspaceId,
        List<String> kbIds
    ) {
        return requireBindable(tenantId, workspaceId, kbIds);
    }

    static KnowledgeBindingValidator none() {
        return (tenantId, workspaceId, kbIds) -> {
            if (kbIds != null && !kbIds.isEmpty()) {
                throw PlatformException.invalid("Knowledge binding is not available");
            }
            return List.of();
        };
    }
}
