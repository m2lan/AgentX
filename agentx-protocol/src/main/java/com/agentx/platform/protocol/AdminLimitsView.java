package com.agentx.platform.protocol;

import java.math.BigDecimal;
import java.util.List;

/**
 * Administrator-only read-only snapshot of the configured base limits and
 * per-principal overrides. This is configuration, not usage or user data.
 */
public record AdminLimitsView(
    BasePolicy base,
    String currency,
    List<OverrideView> overrides
) {

    public record BasePolicy(
        RunStartsLimit runStarts,
        TokensLimit tokens,
        CostLimit cost
    ) {
    }

    public record RunStartsLimit(long max, long windowSeconds) {
    }

    public record TokensLimit(long max, long windowHours) {
    }

    public record CostLimit(BigDecimal max, long windowHours) {
    }

    public record OverrideView(
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId,
        Long maxRunStarts,
        Long maxTokens,
        BigDecimal maxCost
    ) {
    }
}
