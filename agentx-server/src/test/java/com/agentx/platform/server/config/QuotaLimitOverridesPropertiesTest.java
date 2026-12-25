package com.agentx.platform.server.config;

import com.agentx.platform.core.quota.QuotaLimitOverride;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QuotaLimitOverridesPropertiesTest {

    @Test
    void bindsOverridesWithNullableLimitsAndScopeFields() {
        QuotaLimitOverridesProperties properties = new Binder(
            new MapConfigurationPropertySource(Map.of(
                "agentx.limits.overrides[0].tenant-id", "tenant-a",
                "agentx.limits.overrides[0].max-run-starts", "2",
                "agentx.limits.overrides[0].max-tokens", "50",
                "agentx.limits.overrides[0].max-cost", "0.50",
                "agentx.limits.overrides[1].tenant-id", "tenant-a",
                "agentx.limits.overrides[1].workspace-id", "workspace-1",
                "agentx.limits.overrides[1].external-user-id", "alice",
                "agentx.limits.overrides[1].max-tokens", "10"
            )))
            .bind("agentx.limits", QuotaLimitOverridesProperties.class)
            .get();

        List<QuotaLimitOverride> overrides = properties.toOverrides();
        assertEquals(2, overrides.size());
        QuotaLimitOverride tenant = overrides.get(0);
        assertEquals("tenant-a", tenant.tenantId());
        assertEquals(2L, tenant.maxRunStarts());
        assertEquals(50L, tenant.maxTokens());
        assertEquals(new BigDecimal("0.50"), tenant.maxCost());
        assertEquals(1, tenant.specificity());

        QuotaLimitOverride user = overrides.get(1);
        assertEquals(3, user.specificity());
        assertEquals(10L, user.maxTokens());
        assertEquals(null, user.maxRunStarts());
        assertEquals(null, user.maxCost());
    }

    @Test
    void rejectsOverridesWithoutAScopeOrLimitAndNegativeValues() {
        QuotaLimitOverridesProperties noScope = new QuotaLimitOverridesProperties();
        QuotaLimitOverridesProperties.Override emptyScope =
            new QuotaLimitOverridesProperties.Override();
        emptyScope.setMaxTokens(10L);
        noScope.setOverrides(List.of(emptyScope));
        assertThrows(IllegalArgumentException.class, noScope::toOverrides);

        QuotaLimitOverridesProperties noLimit = new QuotaLimitOverridesProperties();
        QuotaLimitOverridesProperties.Override scopeOnly =
            new QuotaLimitOverridesProperties.Override();
        scopeOnly.setTenantId("tenant-a");
        noLimit.setOverrides(List.of(scopeOnly));
        assertThrows(IllegalArgumentException.class, noLimit::toOverrides);

        for (String field : List.of("tenant-id", "max-tokens", "max-cost")) {
            QuotaLimitOverridesProperties invalid = new QuotaLimitOverridesProperties();
            QuotaLimitOverridesProperties.Override override =
                new QuotaLimitOverridesProperties.Override();
            if (field.equals("tenant-id")) {
                override.setTenantId(" ");
                override.setMaxTokens(1L);
            } else if (field.equals("max-tokens")) {
                override.setTenantId("tenant-a");
                override.setMaxTokens(-1L);
            } else {
                override.setTenantId("tenant-a");
                override.setMaxCost(new BigDecimal("-0.01"));
            }
            invalid.setOverrides(List.of(override));
            assertThrows(IllegalArgumentException.class, invalid::toOverrides, field);
        }
    }
}
