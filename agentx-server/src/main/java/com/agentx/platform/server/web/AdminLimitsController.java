package com.agentx.platform.server.web;

import com.agentx.platform.core.pricing.ModelCostEstimator;
import com.agentx.platform.core.quota.QuotaLimitOverride;
import com.agentx.platform.core.quota.RunLimitPolicy;
import com.agentx.platform.protocol.AdminLimitsView;
import com.agentx.platform.server.config.QuotaLimitOverridesProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Administrator-only read-only view of the configured base quotas and
 * per-principal overrides. This never returns usage, identities or tokens.
 */
@RestController
@RequestMapping("/v1/admin/limits")
public class AdminLimitsController {

    private final AdminKeyVerifier adminKeys;
    private final RunLimitPolicy baseLimits;
    private final QuotaLimitOverridesProperties overridesProperties;
    private final ModelCostEstimator costEstimator;

    public AdminLimitsController(
        AdminKeyVerifier adminKeys,
        RunLimitPolicy baseLimits,
        QuotaLimitOverridesProperties overridesProperties,
        ModelCostEstimator costEstimator
    ) {
        this.adminKeys = adminKeys;
        this.baseLimits = baseLimits;
        this.overridesProperties = overridesProperties;
        this.costEstimator = costEstimator;
    }

    @GetMapping
    public AdminLimitsView get(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        List<QuotaLimitOverride> overrides = overridesProperties.toOverrides();
        return new AdminLimitsView(
            new AdminLimitsView.BasePolicy(
                new AdminLimitsView.RunStartsLimit(
                    baseLimits.maxRunStarts(),
                    baseLimits.runStartWindow().toSeconds()
                ),
                new AdminLimitsView.TokensLimit(
                    baseLimits.maxTokens(),
                    baseLimits.tokenWindow().toHours()
                ),
                new AdminLimitsView.CostLimit(
                    baseLimits.maxCost(),
                    baseLimits.costWindow().toHours()
                )
            ),
            costEstimator.currency(),
            overrides.stream().map(override -> new AdminLimitsView.OverrideView(
                override.tenantId(),
                override.workspaceId(),
                override.agentId(),
                override.externalUserId(),
                override.maxRunStarts(),
                override.maxTokens(),
                override.maxCost()
            )).toList()
        );
    }
}
