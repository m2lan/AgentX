package com.agentx.platform.core.runtime;

import java.util.Map;
import java.util.List;
import java.util.Set;

public record RuntimeRequest(
    String runId,
    String sessionId,
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    String input,
    Map<String, Object> context,
    List<ConversationTurn> history,
    Set<String> roles
) {

    public RuntimeRequest {
        history = history == null ? List.of() : List.copyOf(history);
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public RuntimeRequest(
        String runId,
        String sessionId,
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        String input,
        Map<String, Object> context,
        List<ConversationTurn> history
    ) {
        this(
            runId, sessionId, tenantId, workspaceId, externalUserId, agentId, input, context,
            history, Set.of());
    }

    public RuntimeRequest(
        String runId,
        String sessionId,
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        String input,
        Map<String, Object> context
    ) {
        this(
            runId, sessionId, tenantId, workspaceId, externalUserId, agentId, input, context,
            List.of(), Set.of());
    }
}
