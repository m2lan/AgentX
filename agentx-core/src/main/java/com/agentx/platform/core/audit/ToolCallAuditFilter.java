package com.agentx.platform.core.audit;

import java.time.Instant;

/**
 * Immutable narrowing filter for a scoped tool-call audit query. A null field
 * means that dimension is not constrained.
 *
 * <p>Scope (tenant, workspace, agent) is deliberately not part of the filter:
 * it always comes from the authenticated principal and cannot be widened by a
 * request parameter.</p>
 */
public record ToolCallAuditFilter(
    String runId,
    String externalUserId,
    String toolName,
    String eventType,
    Instant from,
    Instant to
) {
}
