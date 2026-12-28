package com.agentx.platform.core.runtime;

import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * Per-run invocation request. {@code agentConfig} is present only for a run
 * pinned to a managed published version; null means the legacy unmanaged host
 * configuration. It is resolved by the server from stored state and never from
 * request bodies or model output.
 */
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
    Set<String> roles,
    AgentRunConfiguration agentConfig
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
        List<ConversationTurn> history,
        Set<String> roles
    ) {
        this(
            runId, sessionId, tenantId, workspaceId, externalUserId, agentId, input, context,
            history, roles, null);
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
            history, Set.of(), null);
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
            List.of(), Set.of(), null);
    }
}
