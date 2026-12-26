package com.agentx.platform.server.web;

import com.agentx.platform.connector.mcp.McpRefreshScheduler;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.McpScheduleView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpScheduleControllerTest {

    private static final String ADMIN_KEY = "agentx-admin-test-key-0123456789";

    @Test
    void reportsConfiguredScheduleFieldsAndRequiresAdmin() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
            "agentx.connectors.mcp.enabled", "true",
            "agentx.connectors.mcp.refresh.enabled", "true",
            "agentx.connectors.mcp.refresh.interval-ms", "30000")));
        McpScheduleController controller = new McpScheduleController(
            new AdminKeyVerifier(ADMIN_KEY),
            environment,
            new StaticListableBeanFactory().getBeanProvider(McpRefreshScheduler.class));

        McpScheduleView view = controller.schedule(ADMIN_KEY);
        assertTrue(view.mcpEnabled());
        assertTrue(view.refreshEnabled());
        assertEquals(30000L, view.refreshIntervalMs());
        assertFalse(view.schedulerPresent());

        McpScheduleView defaults = new McpScheduleController(
            new AdminKeyVerifier(ADMIN_KEY),
            new StandardEnvironment(),
            new StaticListableBeanFactory().getBeanProvider(McpRefreshScheduler.class))
            .schedule(ADMIN_KEY);
        assertFalse(defaults.mcpEnabled());
        assertFalse(defaults.refreshEnabled());
        assertEquals(60000L, defaults.refreshIntervalMs());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.schedule(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.schedule(ADMIN_KEY + "-wrong")).code());
    }
}
