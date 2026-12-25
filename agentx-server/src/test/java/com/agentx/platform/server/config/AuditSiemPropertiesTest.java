package com.agentx.platform.server.config;

import com.agentx.platform.server.audit.AuditSiemSettings;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditSiemPropertiesTest {

    @Test
    void bindsEnabledWebhookSettingsAndRedactsBearerToken() {
        AuditSiemProperties properties = new Binder(
            new MapConfigurationPropertySource(Map.of(
                "agentx.audit.siem.enabled", "true",
                "agentx.audit.siem.url", "http://127.0.0.1:9999/siem",
                "agentx.audit.siem.bearer-token", "synthetic-siem-token",
                "agentx.audit.siem.request-timeout-ms", "2500",
                "agentx.audit.siem.max-rows", "50"
            )))
            .bind("agentx.audit.siem", AuditSiemProperties.class)
            .get();

        assertTrue(properties.isEnabled());
        AuditSiemSettings settings = properties.toSettings();
        assertEquals("http://127.0.0.1:9999/siem", settings.url().toString());
        assertEquals("synthetic-siem-token", settings.bearerToken());
        assertEquals(2500, settings.requestTimeout().toMillis());
        assertEquals(50, settings.maxRows());
        assertFalse(settings.toString().contains("synthetic-siem-token"));
    }

    @Test
    void rejectsMissingUnsafeUrlTimeoutAndRowBounds() {
        AuditSiemProperties missingUrl = new AuditSiemProperties();
        assertThrows(IllegalArgumentException.class, missingUrl::toSettings);

        for (String url : new String[]{
            "ftp://example.test/siem",
            "http://user:pass@example.test/siem",
            "http://example.test/siem?token=x",
            "http://example.test/siem#frag",
            "/siem"
        }) {
            AuditSiemProperties properties = properties();
            properties.setUrl(url);
            assertThrows(IllegalArgumentException.class, properties::toSettings, url);
        }

        AuditSiemProperties shortTimeout = properties();
        shortTimeout.setRequestTimeoutMs(99);
        assertThrows(IllegalArgumentException.class, shortTimeout::toSettings);
        AuditSiemProperties tooManyRows = properties();
        tooManyRows.setMaxRows(0);
        assertThrows(IllegalArgumentException.class, tooManyRows::toSettings);
    }

    private static AuditSiemProperties properties() {
        AuditSiemProperties properties = new AuditSiemProperties();
        properties.setUrl("https://siem.example.test/hook");
        return properties;
    }
}
