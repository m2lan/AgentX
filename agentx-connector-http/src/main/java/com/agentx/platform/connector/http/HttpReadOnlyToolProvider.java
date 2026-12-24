package com.agentx.platform.connector.http;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Exposes only HTTP tools whose explicit tenant/workspace/agent/user scope
 * matches the authenticated run request. A configured tool is never global by
 * default: {@link HttpReadOnlyToolConfig#allowedTenants()} must be non-empty.
 */
public final class HttpReadOnlyToolProvider implements ReadOnlyToolProvider {

    private final List<Binding> bindings;

    public HttpReadOnlyToolProvider(List<HttpReadOnlyToolConfig> configs) {
        this(configs, null);
    }

    public HttpReadOnlyToolProvider(
        List<HttpReadOnlyToolConfig> configs,
        DelegatedCredentialProvider credentialProvider
    ) {
        Objects.requireNonNull(configs, "configs");
        Set<String> names = new HashSet<>();
        this.bindings = configs.stream()
            .map(config -> {
                Objects.requireNonNull(config, "config");
                String normalizedName = config.name().toLowerCase(Locale.ROOT);
                if (!names.add(normalizedName)) {
                    throw new IllegalArgumentException("Duplicate HTTP tool name: " + config.name());
                }
                return new Binding(new HttpReadOnlyTool(config, credentialProvider), config);
            })
            .toList();
    }

    @Override
    public List<ReadOnlyTool> toolsFor(RuntimeRequest request) {
        Objects.requireNonNull(request, "request");
        return bindings.stream()
            .filter(binding -> binding.matches(request))
            .map(Binding::tool)
            .map(ReadOnlyTool.class::cast)
            .toList();
    }

    private record Binding(HttpReadOnlyTool httpTool, HttpReadOnlyToolConfig config) {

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

        private ReadOnlyTool tool() {
            return httpTool;
        }
    }
}
