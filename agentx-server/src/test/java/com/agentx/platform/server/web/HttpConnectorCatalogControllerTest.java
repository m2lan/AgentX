package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.HttpConnectorCatalogView;
import com.agentx.platform.server.config.HttpConnectorProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpConnectorCatalogControllerTest {

    private static final String ADMIN_KEY = "test-admin-key-alert-config-0001";

    @Test
    void listsOnlyConfiguredToolNamesAndRequiresAdmin() {
        HttpConnectorProperties properties = new HttpConnectorProperties();
        properties.setEnabled(true);
        HttpConnectorProperties.Tool read = new HttpConnectorProperties.Tool();
        read.setName("customer_read");
        properties.setTools(List.of(read));
        HttpConnectorProperties.WriteTool write = new HttpConnectorProperties.WriteTool();
        write.setName("customer_write");
        properties.setWriteTools(List.of(write));
        HttpConnectorProperties.OpenApi readOpenApi = new HttpConnectorProperties.OpenApi();
        readOpenApi.setName("crm-read");
        readOpenApi.setAllowedOperationIds(List.of("getCustomer"));
        properties.setOpenapi(List.of(readOpenApi));
        HttpConnectorProperties.OpenApiWrite writeOpenApi =
            new HttpConnectorProperties.OpenApiWrite();
        writeOpenApi.setName("crm-write");
        writeOpenApi.setAllowedOperationIds(List.of("updateCustomer"));
        properties.setOpenapiWrite(List.of(writeOpenApi));

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource(
            "test", Map.of("agentx.connectors.http.enabled", "true")));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("httpConnectorProperties", properties);
        HttpConnectorCatalogController controller = new HttpConnectorCatalogController(
            new AdminKeyVerifier(ADMIN_KEY),
            environment,
            beans.getBeanProvider(HttpConnectorProperties.class));

        HttpConnectorCatalogView view = controller.catalog(ADMIN_KEY);
        assertTrue(view.enabled());
        assertEquals(List.of("customer_read"), view.readToolNames());
        assertEquals(List.of("customer_write"), view.writeToolNames());
        assertEquals("crm-read", view.readOpenApi().get(0).name());
        assertEquals(List.of("getCustomer"), view.readOpenApi().get(0).allowedOperationIds());
        assertEquals("crm-write", view.writeOpenApi().get(0).name());
        assertEquals(List.of("updateCustomer"), view.writeOpenApi().get(0).allowedOperationIds());

        HttpConnectorCatalogController disabled = new HttpConnectorCatalogController(
            new AdminKeyVerifier(ADMIN_KEY),
            new StandardEnvironment(),
            new StaticListableBeanFactory().getBeanProvider(HttpConnectorProperties.class));
        HttpConnectorCatalogView empty = disabled.catalog(ADMIN_KEY);
        assertFalse(empty.enabled());
        assertTrue(empty.readToolNames().isEmpty());
        assertTrue(empty.writeToolNames().isEmpty());
        assertTrue(empty.readOpenApi().isEmpty());
        assertTrue(empty.writeOpenApi().isEmpty());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.catalog(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.catalog(ADMIN_KEY + "-wrong")).code());
    }
}
