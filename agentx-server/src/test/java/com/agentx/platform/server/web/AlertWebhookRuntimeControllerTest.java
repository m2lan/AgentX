package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AlertWebhookRuntimeStatusView;
import com.agentx.platform.server.observability.AlertWebhookScheduler;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.StandardEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AlertWebhookRuntimeControllerTest {

    private static final String ADMIN_KEY = "agentx-admin-test-key-0123456789";

    @Test
    void requiresAdminAndReportsDisabledSchedulerWithoutError() {
        AlertWebhookRuntimeController controller = new AlertWebhookRuntimeController(
            new AdminKeyVerifier(ADMIN_KEY),
            new StandardEnvironment(),
            new StaticListableBeanFactory().getBeanProvider(AlertWebhookScheduler.class));

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.runtime(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.runtime(ADMIN_KEY + "-wrong")).code());
        AlertWebhookRuntimeStatusView view = controller.runtime(ADMIN_KEY);
        assertFalse(view.webhookEnabled());
        assertFalse(view.scheduleEnabled());
        assertFalse(view.schedulerPresent());
        assertNull(view.lastAttemptAt());
        assertNull(view.lastError());
        assertEquals(0, view.lastAlerts());
        assertFalse(view.lastDelivered());
    }
}
