package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.pricing.ModelCostEstimator;
import com.agentx.platform.core.pricing.ModelPricing;
import com.agentx.platform.core.quota.RunLimitPolicy;
import com.agentx.platform.protocol.AdminLimitsView;
import com.agentx.platform.server.config.QuotaLimitOverridesProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminLimitsControllerTest {

    private static final String ADMIN_KEY = "agentx-admin-test-key-0123456789";

    @Test
    void returnsConfiguredBaseLimitsAndOverridesOnlyToAdmin() {
        QuotaLimitOverridesProperties properties = new QuotaLimitOverridesProperties();
        QuotaLimitOverridesProperties.Override override = new QuotaLimitOverridesProperties.Override();
        override.setTenantId("tenant-a");
        override.setExternalUserId("alice");
        override.setMaxTokens(100L);
        override.setMaxCost(new BigDecimal("2.5"));
        properties.setOverrides(List.of(override));
        AdminLimitsController controller = new AdminLimitsController(
            new AdminKeyVerifier(ADMIN_KEY),
            new RunLimitPolicy(
                10, Duration.ofSeconds(60), 1000, Duration.ofHours(2),
                new BigDecimal("5.5"), Duration.ofHours(24)),
            properties,
            new ModelCostEstimator(ModelPricing.none(), "USD")
        );

        AdminLimitsView view = controller.get(ADMIN_KEY);
        assertEquals(10, view.base().runStarts().max());
        assertEquals(60, view.base().runStarts().windowSeconds());
        assertEquals(1000, view.base().tokens().max());
        assertEquals(2, view.base().tokens().windowHours());
        assertEquals(new BigDecimal("5.5"), view.base().cost().max());
        assertEquals(24, view.base().cost().windowHours());
        assertEquals("USD", view.currency());
        assertEquals(1, view.overrides().size());
        assertEquals("tenant-a", view.overrides().get(0).tenantId());
        assertEquals("alice", view.overrides().get(0).externalUserId());
        assertNull(view.overrides().get(0).maxRunStarts());
        assertEquals(100L, view.overrides().get(0).maxTokens());
        assertEquals(new BigDecimal("2.5"), view.overrides().get(0).maxCost());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.get(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.get(ADMIN_KEY + "-wrong")).code());
    }
}
