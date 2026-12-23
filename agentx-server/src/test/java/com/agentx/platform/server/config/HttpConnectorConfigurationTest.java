package com.agentx.platform.server.config;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpConnectorConfigurationTest {

    @Test
    void bindsExplicitHttpToolConfigurationAndFiltersByScope() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.tools[0].name", "lookup_customer");
        source.put("agentx.connectors.http.tools[0].description", "Read-only lookup");
        source.put("agentx.connectors.http.tools[0].base-url", "http://127.0.0.1:1");
        source.put("agentx.connectors.http.tools[0].path", "/customers/{customerId}");
        source.put("agentx.connectors.http.tools[0].input-schema.type", "object");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.customerId.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.status.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.updatedSince.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.required[0]", "customerId");
        source.put("agentx.connectors.http.tools[0].query.status", "status");
        source.put("agentx.connectors.http.tools[0].query.updatedSince", "updatedSince");
        source.put("agentx.connectors.http.tools[0].headers.Authorization", "Bearer synthetic-not-real");
        source.put("agentx.connectors.http.tools[0].headers.X-Custom-Header", "trace-value");
        source.put("agentx.connectors.http.tools[0].allowed-tenants[0]", "tenant-a");
        source.put("agentx.connectors.http.tools[0].allowed-agents[0]", "agent-1");
        source.put("agentx.connectors.http.tools[0].max-response-bytes", "1024");

        HttpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();
        ReadOnlyToolProvider provider =
            configuration.httpReadOnlyToolProvider(properties);

        assertEquals(1, provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-1")).size());
        assertTrue(provider.toolsFor(request("tenant-b", "workspace-1", "alice", "agent-1")).isEmpty());
        assertTrue(provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-2")).isEmpty());
        assertFalse(properties.getTools().get(0).getHeaders().isEmpty());
        assertEquals("lookup_customer", provider.toolsFor(
            request("tenant-a", "workspace-1", "alice", "agent-1")).get(0).descriptor().name());
        assertTrue(properties.getTools().get(0).getQuery().containsKey("updatedSince"));
        assertTrue(properties.getTools().get(0).getHeaders().containsKey("X-Custom-Header"));
    }

    @Test
    void enablingTheConnectorWithoutToolsFailsFast() {
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        assertThrows(IllegalStateException.class,
            () -> configuration.httpReadOnlyToolProvider(new HttpConnectorProperties()));
    }

    private static RuntimeRequest request(
        String tenantId,
        String workspaceId,
        String user,
        String agentId
    ) {
        return new RuntimeRequest(
            "run_http_config", "sess_http_config",
            tenantId, workspaceId, user, agentId, "hello", Map.of());
    }
}
