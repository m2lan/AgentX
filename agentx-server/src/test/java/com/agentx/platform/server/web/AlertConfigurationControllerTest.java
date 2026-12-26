package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AlertConfigurationView;
import com.agentx.platform.server.config.AlertThresholdsProperties;
import com.agentx.platform.server.config.AlertWebhookProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertConfigurationControllerTest {

    private static final String ADMIN_KEY = "test-admin-key-alert-config-0001";

    @Test
    void returnsOnlySafeConfigurationFieldsToAdmin() {
        AlertThresholdsProperties thresholds = new AlertThresholdsProperties();
        thresholds.setFailedRunsThreshold(3L);
        thresholds.setPendingApprovalsThreshold(0L);
        AlertWebhookProperties webhook = new AlertWebhookProperties();
        webhook.setEnabled(true);
        webhook.setUrl("https://alerts.example.invalid/hook");
        webhook.setBearerToken("test-bearer-token-not-for-output");
        webhook.setRequestTimeoutMs(2500L);
        webhook.setSchedule(new AlertWebhookProperties.Schedule());
        webhook.getSchedule().setEnabled(true);
        webhook.getSchedule().setIntervalMs(30000L);
        AlertConfigurationController controller = new AlertConfigurationController(
            new AdminKeyVerifier(ADMIN_KEY), thresholds, webhook);

        AlertConfigurationView view = controller.config(ADMIN_KEY);
        assertEquals(3L, view.failedRunsThreshold());
        assertNull(view.failedToolEventsThreshold());
        assertEquals(0L, view.pendingApprovalsThreshold());
        assertTrue(view.webhookEnabled());
        assertTrue(view.webhookUrlConfigured());
        assertEquals(2500L, view.webhookRequestTimeoutMs());
        assertTrue(view.webhookScheduleEnabled());
        assertEquals(30000L, view.webhookScheduleIntervalMs());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.config(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.config(ADMIN_KEY + "-wrong")).code());

        AlertWebhookProperties disabled = new AlertWebhookProperties();
        AlertConfigurationView empty = new AlertConfigurationController(
            new AdminKeyVerifier(ADMIN_KEY), new AlertThresholdsProperties(), disabled)
            .config(ADMIN_KEY);
        assertFalse(empty.webhookEnabled());
        assertFalse(empty.webhookUrlConfigured());
        assertFalse(empty.webhookScheduleEnabled());
    }
}
