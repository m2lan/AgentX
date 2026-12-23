package com.agentx.platform.core.runtime;

import java.util.Map;
import java.util.List;

public record RuntimeRequest(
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

    public RuntimeRequest {
        history = history == null ? List.of() : List.copyOf(history);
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
        this(runId, sessionId, tenantId, workspaceId, externalUserId, agentId, input, context, List.of());
    }
}
