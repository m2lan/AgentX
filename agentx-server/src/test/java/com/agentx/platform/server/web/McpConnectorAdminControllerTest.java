package com.agentx.platform.server.web;

import com.agentx.platform.connector.mcp.McpConnector;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class McpConnectorAdminControllerTest {

    private static final String ADMIN_KEY = "mcp-admin-test-key-00000000000000001";

    @Test
    void requiresAdminKeyAndReportsMissingConnector() {
        McpConnectorAdminController controller = new McpConnectorAdminController(
            new AdminKeyVerifier(ADMIN_KEY),
            new StaticListableBeanFactory().getBeanProvider(McpConnector.class));

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.refresh(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.refresh("wrong-admin-key-0000000000000000001")).code());
        assertEquals(PlatformException.Code.NOT_FOUND,
            assertThrows(PlatformException.class,
                () -> controller.refresh(ADMIN_KEY)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.status(null)).code());
        assertEquals(PlatformException.Code.NOT_FOUND,
            assertThrows(PlatformException.class,
                () -> controller.status(ADMIN_KEY)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.tools(null)).code());
        assertEquals(PlatformException.Code.NOT_FOUND,
            assertThrows(PlatformException.class,
                () -> controller.tools(ADMIN_KEY)).code());
    }
}
