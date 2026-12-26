package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import com.agentx.platform.core.tool.WriteToolProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.time.Instant;

/**
 * Connects to explicitly configured MCP servers, discovers their tool
 * catalogs at startup and on explicit refresh, and exposes only allowlisted
 * tools through the existing read-only and write provider ports.
 *
 * <p>Read-only classification comes only from {@code readOnlyTools} in
 * administrator configuration. MCP {@code annotations.readOnlyHint} and other
 * server-supplied hints are deliberately ignored, so every allowed tool that
 * is not explicitly read-only is an approval-gated write tool.</p>
 */
public final class McpConnector {

    private static final Logger log = LoggerFactory.getLogger(McpConnector.class);
    private static final int MAX_DESCRIPTION_LENGTH = 2_000;

    private final List<McpServerConfig> configs;
    private final DelegatedCredentialProvider credentialProvider;
    private volatile List<BoundServer> servers;
    private volatile McpRefreshStatus refreshStatus;

    public McpConnector(List<McpServerConfig> configs) {
        this(configs, Set.of(), null);
    }

    /**
     * @param reservedToolNames names already owned by another connector;
     *                          compared case-insensitively to the explicit
     *                          allowed tool names before any network call
     */
    public McpConnector(List<McpServerConfig> configs, Set<String> reservedToolNames) {
        this(configs, reservedToolNames, null);
    }

    /**
     * @param credentialProvider host-supplied per-invocation credential
     *                           resolver; required when any server declares
     *                           {@code credentialHeader}
     */
    public McpConnector(
        List<McpServerConfig> configs,
        Set<String> reservedToolNames,
        DelegatedCredentialProvider credentialProvider
    ) {
        Objects.requireNonNull(configs, "configs");
        if (configs.isEmpty()) {
            throw new IllegalArgumentException("At least one MCP server must be configured");
        }
        Set<String> serverNames = new HashSet<>();
        Set<String> toolNames = new HashSet<>();
        if (reservedToolNames != null) {
            for (String name : reservedToolNames) {
                if (name != null) {
                    toolNames.add(name.toLowerCase(Locale.ROOT));
                }
            }
        }
        for (McpServerConfig config : configs) {
            Objects.requireNonNull(config, "config");
            if (!serverNames.add(config.name().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate MCP server name: " + config.name());
            }
            if (config.credentialHeader() != null && credentialProvider == null) {
                throw new IllegalArgumentException(
                    "MCP server '" + config.name() + "' declares credential-header but no "
                        + "DelegatedCredentialProvider is available");
            }
            for (String tool : config.allowedTools()) {
                if (!toolNames.add(tool.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException(
                        "Duplicate connector/MCP tool name: " + tool);
                }
            }
        }
        this.configs = List.copyOf(configs);
        this.credentialProvider = credentialProvider;
        this.servers = List.copyOf(discoverTools());
        Instant initializedAt = Instant.now();
        this.refreshStatus = statusFor(
            this.servers, initializedAt, initializedAt, null, null);
    }

    /**
     * Re-discovers all configured server catalogs, then atomically publishes
     * the new tool snapshot. A failed discovery leaves the previous snapshot
     * active; in-flight invocations keep their old client/tool references.
     */
    public synchronized McpRefreshResult refreshTools() {
        Instant attemptedAt = Instant.now();
        McpRefreshStatus previous = refreshStatus;
        try {
            List<BoundServer> refreshed = discoverTools();
            this.servers = List.copyOf(refreshed);
            this.refreshStatus = statusFor(
                refreshed, attemptedAt, attemptedAt, previous.lastFailureAt(), null);
            int readOnly = 0;
            int write = 0;
            for (BoundServer server : refreshed) {
                readOnly += server.readOnlyTools().size();
                write += server.writeTools().size();
            }
            return new McpRefreshResult(refreshed.size(), readOnly, write);
        } catch (RuntimeException failure) {
            this.refreshStatus = statusFor(
                servers, attemptedAt, previous.lastSuccessAt(), attemptedAt,
                failure.getClass().getSimpleName());
            throw failure;
        }
    }

    public McpRefreshStatus refreshStatus() {
        return refreshStatus;
    }

    /**
     * Current published tool names and access classification only.
     */
    public List<McpToolCatalogEntry> toolCatalog() {
        List<McpToolCatalogEntry> entries = new ArrayList<>();
        for (BoundServer server : servers) {
            for (ReadOnlyTool tool : server.readOnlyTools()) {
                entries.add(new McpToolCatalogEntry(
                    server.config().name(), tool.descriptor().name(), true));
            }
            for (WriteTool tool : server.writeTools()) {
                entries.add(new McpToolCatalogEntry(
                    server.config().name(), tool.descriptor().name(), false));
            }
        }
        return List.copyOf(entries);
    }

    private static McpRefreshStatus statusFor(
        List<BoundServer> snapshot,
        Instant lastAttemptAt,
        Instant lastSuccessAt,
        Instant lastFailureAt,
        String lastError
    ) {
        int readOnly = 0;
        int write = 0;
        for (BoundServer server : snapshot) {
            readOnly += server.readOnlyTools().size();
            write += server.writeTools().size();
        }
        return new McpRefreshStatus(
            snapshot.size(), readOnly, write,
            lastAttemptAt, lastSuccessAt, lastFailureAt, lastError);
    }

    private List<BoundServer> discoverTools() {
        List<BoundServer> bound = new ArrayList<>();
        for (McpServerConfig config : configs) {
            try {
                McpClient client = new McpClient(config);
                client.initialize();
                Map<String, McpToolInfo> discovered = new LinkedHashMap<>();
                for (McpToolInfo info : client.listTools()) {
                    discovered.put(info.name(), info);
                }
                List<ReadOnlyTool> readOnly = new ArrayList<>();
                List<WriteTool> write = new ArrayList<>();
                for (String allowed : config.allowedTools()) {
                    McpToolInfo info = discovered.get(allowed);
                    if (info == null) {
                        throw new IllegalArgumentException(
                            "does not expose allowed tool: " + allowed);
                    }
                    ToolDescriptor descriptor = descriptor(config.name(), info);
                    boolean credentialRequired = config.credentialHeader() != null;
                    if (config.readOnlyTools().contains(allowed)) {
                        readOnly.add(new McpReadOnlyTool(
                            client, descriptor, config.name(), credentialRequired, credentialProvider));
                    } else {
                        write.add(new McpWriteTool(
                            client, descriptor, config.name(), credentialRequired, credentialProvider));
                    }
                }
                bound.add(new BoundServer(config, List.copyOf(readOnly), List.copyOf(write)));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                    "Invalid MCP connector '" + config.name() + "': " + e.getMessage(), e);
            }
        }
        return List.copyOf(bound);
    }

    public ReadOnlyToolProvider readOnlyToolProvider() {
        return request -> {
            Objects.requireNonNull(request, "request");
            List<BoundServer> snapshot = servers;
            return snapshot.stream()
                .filter(server -> server.matches(request))
                .flatMap(server -> server.readOnlyTools().stream())
                .toList();
        };
    }

    public WriteToolProvider writeToolProvider() {
        return request -> {
            Objects.requireNonNull(request, "request");
            List<BoundServer> snapshot = servers;
            return snapshot.stream()
                .filter(server -> server.matches(request))
                .flatMap(server -> server.writeTools().stream())
                .toList();
        };
    }

    private static ToolDescriptor descriptor(String serverName, McpToolInfo info) {
        Map<String, Object> schema = info.inputSchema();
        if (!"object".equals(schema.get("type"))) {
            throw new IllegalArgumentException(
                "tool '" + info.name() + "' inputSchema must have type object");
        }
        String description = info.description();
        if (description == null || description.isBlank()) {
            description = "MCP tool " + info.name();
        } else {
            description = description.strip();
        }
        if (description.length() > MAX_DESCRIPTION_LENGTH) {
            description = description.substring(0, MAX_DESCRIPTION_LENGTH - 3) + "...";
        }
        try {
            return new ToolDescriptor(info.name(), description, schema);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                "MCP server '" + serverName + "' tool '" + info.name() + "': "
                    + e.getMessage(), e);
        }
    }

    private record BoundServer(
        McpServerConfig config,
        List<ReadOnlyTool> readOnlyTools,
        List<WriteTool> writeTools
    ) {

        private boolean matches(RuntimeRequest request) {
            return config.allowedTenants().contains(request.tenantId())
                && (config.allowedWorkspaces().isEmpty()
                    || config.allowedWorkspaces().contains(request.workspaceId()))
                && (config.allowedAgents().isEmpty()
                    || config.allowedAgents().contains(request.agentId()))
                && (config.allowedUsers().isEmpty()
                    || config.allowedUsers().contains(request.externalUserId()))
                && (config.allowedRoles().isEmpty()
                    || request.roles().stream().anyMatch(config.allowedRoles()::contains));
        }
    }

    private static final class McpReadOnlyTool implements ReadOnlyTool {

        private final McpClient client;
        private final ToolDescriptor descriptor;
        private final String serverName;
        private final boolean credentialRequired;
        private final DelegatedCredentialProvider credentialProvider;

        private McpReadOnlyTool(
            McpClient client,
            ToolDescriptor descriptor,
            String serverName,
            boolean credentialRequired,
            DelegatedCredentialProvider credentialProvider
        ) {
            this.client = client;
            this.descriptor = descriptor;
            this.serverName = serverName;
            this.credentialRequired = credentialRequired;
            this.credentialProvider = credentialProvider;
        }

        @Override
        public ToolDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public ToolResult invoke(ToolInvocation invocation) {
            return invokeTool(client, descriptor, invocation, null,
                credentialRequired, credentialProvider, serverName);
        }
    }

    private static final class McpWriteTool implements WriteTool {

        private final McpClient client;
        private final ToolDescriptor descriptor;
        private final String serverName;
        private final boolean credentialRequired;
        private final DelegatedCredentialProvider credentialProvider;

        private McpWriteTool(
            McpClient client,
            ToolDescriptor descriptor,
            String serverName,
            boolean credentialRequired,
            DelegatedCredentialProvider credentialProvider
        ) {
            this.client = client;
            this.descriptor = descriptor;
            this.serverName = serverName;
            this.credentialRequired = credentialRequired;
            this.credentialProvider = credentialProvider;
        }

        @Override
        public ToolDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public ToolResult invoke(ToolInvocation invocation) {
            return invokeTool(client, descriptor, invocation, invocation == null
                    ? null : invocation.idempotencyKey(),
                credentialRequired, credentialProvider, serverName);
        }
    }

    private static ToolResult invokeTool(
        McpClient client,
        ToolDescriptor descriptor,
        ToolInvocation invocation,
        String idempotencyKey,
        boolean credentialRequired,
        DelegatedCredentialProvider credentialProvider,
        String serverName
    ) {
        if (invocation == null) {
            return ToolResult.failure("Invalid MCP tool invocation");
        }
        if (!descriptor.name().equals(invocation.toolName())) {
            return ToolResult.failure("Tool name does not match the configured tool");
        }
        String credential = null;
        if (credentialRequired) {
            credential = resolveCredential(
                credentialProvider, invocation, descriptor.name(), serverName);
            if (credential == null) {
                return ToolResult.failure("No delegated credential available");
            }
        }
        return client.callTool(
            descriptor.name(), invocation.arguments(), idempotencyKey, credential);
    }

    private static String resolveCredential(
        DelegatedCredentialProvider provider,
        ToolInvocation invocation,
        String toolName,
        String serverName
    ) {
        if (provider == null || invocation.context() == null) {
            return null;
        }
        try {
            return provider.credentialFor(invocation.context(), toolName)
                .map(DelegatedCredential::value)
                .orElse(null);
        } catch (RuntimeException failure) {
            log.warn("MCP tool {} on server {} could not resolve a delegated credential ({})",
                toolName, serverName, failure.getClass().getSimpleName());
            return null;
        }
    }
}
