package com.agentx.platform.server.config;

import com.agentx.platform.core.quota.QuotaLimitOverride;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Administrator-configured per-principal quota limit overrides. Scope fields
 * are matched against the server-resolved quota scope; window lengths always
 * stay with the base {@code agentx.limits} policy. More specific matching
 * overrides (more constrained scope fields) win; ties use configured order.
 */
@ConfigurationProperties(prefix = "agentx.limits")
public class QuotaLimitOverridesProperties {

    private List<Override> overrides = new ArrayList<>();

    public List<Override> getOverrides() {
        return overrides;
    }

    public void setOverrides(List<Override> overrides) {
        this.overrides = overrides == null ? new ArrayList<>() : overrides;
    }

    public List<QuotaLimitOverride> toOverrides() {
        List<QuotaLimitOverride> converted = new ArrayList<>(overrides.size());
        for (int index = 0; index < overrides.size(); index++) {
            Override override = overrides.get(index);
            String field = "Invalid agentx.limits.overrides[" + index + "]";
            if (override == null) {
                throw new IllegalArgumentException(field + ": entry must not be null");
            }
            try {
                converted.add(new QuotaLimitOverride(
                    override.getTenantId(),
                    override.getWorkspaceId(),
                    override.getAgentId(),
                    override.getExternalUserId(),
                    override.getMaxRunStarts(),
                    override.getMaxTokens(),
                    override.getMaxCost()
                ));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                    field + ": " + exception.getMessage(), exception);
            }
        }
        return List.copyOf(converted);
    }

    public static class Override {

        private String tenantId;
        private String workspaceId;
        private String agentId;
        private String externalUserId;
        private Long maxRunStarts;
        private Long maxTokens;
        private BigDecimal maxCost;

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getWorkspaceId() {
            return workspaceId;
        }

        public void setWorkspaceId(String workspaceId) {
            this.workspaceId = workspaceId;
        }

        public String getAgentId() {
            return agentId;
        }

        public void setAgentId(String agentId) {
            this.agentId = agentId;
        }

        public String getExternalUserId() {
            return externalUserId;
        }

        public void setExternalUserId(String externalUserId) {
            this.externalUserId = externalUserId;
        }

        public Long getMaxRunStarts() {
            return maxRunStarts;
        }

        public void setMaxRunStarts(Long maxRunStarts) {
            this.maxRunStarts = maxRunStarts;
        }

        public Long getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(Long maxTokens) {
            this.maxTokens = maxTokens;
        }

        public BigDecimal getMaxCost() {
            return maxCost;
        }

        public void setMaxCost(BigDecimal maxCost) {
            this.maxCost = maxCost;
        }
    }
}
