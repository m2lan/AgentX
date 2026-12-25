package com.agentx.platform.core.quota;

import java.math.BigDecimal;

/**
 * Administrator-configured per-principal limit override. Each non-null scope
 * field must equal the server-resolved scope; windows always come from the
 * base policy. Use 0 for a limit field to disable that quota for the matched
 * scope, and null to inherit the base limit.
 */
public record QuotaLimitOverride(
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    Long maxRunStarts,
    Long maxTokens,
    BigDecimal maxCost
) {

    public QuotaLimitOverride {
        if (tenantId == null && workspaceId == null
            && agentId == null && externalUserId == null) {
            throw new IllegalArgumentException(
                "quota override must constrain at least one scope field");
        }
        if (tenantId != null && tenantId.isBlank()) {
            throw new IllegalArgumentException("quota override tenant-id must not be blank");
        }
        if (workspaceId != null && workspaceId.isBlank()) {
            throw new IllegalArgumentException("quota override workspace-id must not be blank");
        }
        if (agentId != null && agentId.isBlank()) {
            throw new IllegalArgumentException("quota override agent-id must not be blank");
        }
        if (externalUserId != null && externalUserId.isBlank()) {
            throw new IllegalArgumentException("quota override external-user-id must not be blank");
        }
        if (maxRunStarts == null && maxTokens == null && maxCost == null) {
            throw new IllegalArgumentException(
                "quota override must set at least one limit field");
        }
        if (maxRunStarts != null && maxRunStarts < 0) {
            throw new IllegalArgumentException("quota override run-starts-max must not be negative");
        }
        if (maxTokens != null && maxTokens < 0) {
            throw new IllegalArgumentException("quota override tokens-max must not be negative");
        }
        if (maxCost != null && maxCost.signum() < 0) {
            throw new IllegalArgumentException("quota override cost-max must not be negative");
        }
    }

    public boolean matches(QuotaScope scope) {
        return (tenantId == null || tenantId.equals(scope.tenantId()))
            && (workspaceId == null || workspaceId.equals(scope.workspaceId()))
            && (agentId == null || agentId.equals(scope.agentId()))
            && (externalUserId == null || externalUserId.equals(scope.externalUserId()));
    }

    /**
     * Number of constrained scope dimensions, used to choose the most specific
     * matching override (ties are resolved by configured order).
     */
    public int specificity() {
        int count = 0;
        if (tenantId != null) count++;
        if (workspaceId != null) count++;
        if (agentId != null) count++;
        if (externalUserId != null) count++;
        return count;
    }

    public RunLimitPolicy applyTo(RunLimitPolicy base) {
        return new RunLimitPolicy(
            maxRunStarts == null ? base.maxRunStarts() : maxRunStarts,
            base.runStartWindow(),
            maxTokens == null ? base.maxTokens() : maxTokens,
            base.tokenWindow(),
            maxCost == null ? base.maxCost() : maxCost,
            base.costWindow()
        );
    }
}
