package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.tool.ToolResult;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpServerConfigTest {

    @Test
    void acceptsValidConfigAndNeverPrintsHeaderValues() {
        McpServerConfig config = valid();

        assertEquals("crm", config.name());
        assertEquals(URI.create("https://mcp.example.test/mcp"), config.endpoint());
        assertEquals(Set.of("lookup_customer"), config.allowedTools());
        assertEquals(Set.of("lookup_customer"), config.readOnlyTools());
        assertEquals(Set.of("tenant-a"), config.allowedTenants());
        assertEquals(Set.of("sales"), config.allowedRoles());
        assertEquals(Map.of("Authorization", "Bearer synthetic-mcp-token"), config.headers());
        assertTrue(config.toString().contains("McpServerConfig"));
        assertFalse(config.toString().contains("synthetic-mcp-token"));
        assertFalse(config.toString().contains("Bearer"));
    }

    @Test
    void rejectsUnsafeEndpointsHeadersAndReservedTransportHeaders() {
        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "crm", URI.create("ftp://mcp.example.test/mcp"), Map.of(),
            Set.of("lookup_customer"), Set.of(), Set.of("tenant-a"), Set.of(), Set.of(),
            Set.of(), Set.of(), Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "crm", URI.create("https://user@mcp.example.test/mcp"), Map.of(),
            Set.of("lookup_customer"), Set.of(), Set.of("tenant-a"), Set.of(), Set.of(),
            Set.of(), Set.of(), Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "crm", URI.create("https://mcp.example.test/mcp?token=example"), Map.of(),
            Set.of("lookup_customer"), Set.of(), Set.of("tenant-a"), Set.of(), Set.of(),
            Set.of(), Set.of(), Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));

        IllegalArgumentException reserved = assertThrows(IllegalArgumentException.class,
            () -> config(Set.of("lookup_customer"), Set.of(), Map.of("Content-Type", "text/plain"),
                Set.of("tenant-a"), Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertTrue(reserved.getMessage().contains("reserved for MCP transport"),
            reserved.getMessage());

        assertThrows(IllegalArgumentException.class, () -> config(
            Set.of("lookup_customer"), Set.of(), Map.of("Authorization", "Bearer bad\r\nvalue"),
            Set.of("tenant-a"), Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertThrows(IllegalArgumentException.class, () -> config(
            Set.of("lookup_customer"), Set.of(), Map.of("Bad Header", "value"),
            Set.of("tenant-a"), Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
    }

    @Test
    void rejectsInvalidAllowlistsScopesAndLimits() {
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
            () -> config(Set.of(), Set.of(), Map.of(), Set.of("tenant-a"),
                Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertTrue(empty.getMessage().contains("allowedTools"), empty.getMessage());

        IllegalArgumentException name = assertThrows(IllegalArgumentException.class,
            () -> config(Set.of("lookup.customer"), Set.of(), Map.of(), Set.of("tenant-a"),
                Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertTrue(name.getMessage().contains("invalid platform tool name"), name.getMessage());

        IllegalArgumentException subset = assertThrows(IllegalArgumentException.class,
            () -> config(Set.of("lookup_customer"), Set.of("write_note"), Map.of(),
                Set.of("tenant-a"), Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertTrue(subset.getMessage().contains("readOnlyTools must be a subset"),
            subset.getMessage());

        IllegalArgumentException tenant = assertThrows(IllegalArgumentException.class,
            () -> config(Set.of("lookup_customer"), Set.of(), Map.of(), Set.of(),
                Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096));
        assertTrue(tenant.getMessage().contains("allowedTenants"), tenant.getMessage());

        assertThrows(IllegalArgumentException.class, () -> config(
            Set.of("lookup_customer"), Set.of(), Map.of(), Set.of("tenant-a"),
            Duration.ZERO, Duration.ofSeconds(3), 4_096));
        assertThrows(IllegalArgumentException.class, () -> config(
            Set.of("lookup_customer"), Set.of(), Map.of(), Set.of("tenant-a"),
            Duration.ofSeconds(2), Duration.ofSeconds(-1), 4_096));
        assertThrows(IllegalArgumentException.class, () -> config(
            Set.of("lookup_customer"), Set.of(), Map.of(), Set.of("tenant-a"),
            Duration.ofSeconds(2), Duration.ofSeconds(3), 0));
        assertThrows(IllegalArgumentException.class, () -> config(
            Set.of("lookup_customer"), Set.of(), Map.of(), Set.of("tenant-a"),
            Duration.ofSeconds(2), Duration.ofSeconds(3), ToolResult.MAX_CONTENT_LENGTH + 1));
    }

    private static McpServerConfig valid() {
        return config(Set.of("lookup_customer"), Set.of("lookup_customer"),
            Map.of("Authorization", "Bearer synthetic-mcp-token"), Set.of("tenant-a"),
            Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096);
    }

    private static McpServerConfig config(
        Set<String> allowedTools,
        Set<String> readOnlyTools,
        Map<String, String> headers,
        Set<String> tenants,
        Duration connectTimeout,
        Duration requestTimeout,
        int maxResponseBytes
    ) {
        return new McpServerConfig(
            "crm",
            URI.create("https://mcp.example.test/mcp"),
            headers,
            new LinkedHashSet<>(List.copyOf(allowedTools)),
            readOnlyTools,
            tenants,
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of("sales"),
            connectTimeout,
            requestTimeout,
            maxResponseBytes
        );
    }
}
