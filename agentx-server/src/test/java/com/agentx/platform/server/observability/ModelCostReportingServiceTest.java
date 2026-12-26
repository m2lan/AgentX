package com.agentx.platform.server.observability;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.metrics.ModelCostLine;
import com.agentx.platform.core.metrics.ModelCostSummary;
import com.agentx.platform.protocol.ModelCostReportView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import com.agentx.platform.server.web.AdminCostController;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ModelCostReportingServiceTest {

    private static final String ADMIN_KEY = "cost-report-test-admin-key-0001";

    @Test
    void reportsAggregateCostsAndValidatesWindowAndAdminKey() {
        ModelCostSummary summary = new ModelCostSummary(
            false, 3,
            List.of(new ModelCostLine(
                "m1", "USD", 3, 300, 150,
                new BigDecimal("0.03"), new BigDecimal("0.06"), new BigDecimal("0.09"))),
            Map.of("USD", new BigDecimal("0.09")));
        ModelCostReportingService service =
            new ModelCostReportingService((from, to) -> summary);
        AdminCostController controller =
            new AdminCostController(new AdminKeyVerifier(ADMIN_KEY), service);

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.summary(
                null, "2026-12-26T00:00:00Z", "2026-12-27T00:00:00Z")).code());
        ModelCostReportView view = controller.summary(
            ADMIN_KEY, "2026-12-26T00:00:00Z", "2026-12-27T00:00:00Z");
        assertEquals(3, view.events());
        assertEquals(1, view.models().size());
        assertEquals("m1", view.models().get(0).modelName());
        assertEquals(new BigDecimal("0.09"), view.totalByCurrency().get("USD"));

        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class, () -> controller.summary(
                ADMIN_KEY, "bad", "2026-12-27T00:00:00Z")).code());
        assertThrows(PlatformException.class, () -> controller.summary(
            ADMIN_KEY, "2026-12-28T00:00:00Z", "2026-12-27T00:00:00Z"));
        assertThrows(PlatformException.class, () -> controller.summary(
            ADMIN_KEY, "2026-12-01T00:00:00Z", "2027-01-02T00:00:00Z"));
        assertThrows(PlatformException.class, () -> controller.summary(ADMIN_KEY, null, null));
    }
}
