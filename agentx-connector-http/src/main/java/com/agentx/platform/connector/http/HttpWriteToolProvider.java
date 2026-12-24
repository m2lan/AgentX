package com.agentx.platform.connector.http;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.WriteTool;
import com.agentx.platform.core.tool.WriteToolProvider;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Exposes HTTP write tools only to runs matching their explicit tenant,
 * workspace, agent and user scopes. Tools still pass through the platform
 * approval gate before this provider's tools are ever invoked.
 */
public final class HttpWriteToolProvider implements WriteToolProvider {

    private final List<Binding> bindings;

    public HttpWriteToolProvider(List<HttpWriteToolConfig> configs) {
        this(configs, null);
    }

    public HttpWriteToolProvider(
        List<HttpWriteToolConfig> configs,
        DelegatedCredentialProvider credentialProvider
    ) {
        Objects.requireNonNull(configs, "configs");
        Set<String> names = new HashSet<>();
        this.bindings = configs.stream()
            .map(config -> {
                Objects.requireNonNull(config, "config");
                String normalizedName = config.name().toLowerCase(Locale.ROOT);
                if (!names.add(normalizedName)) {
                    throw new IllegalArgumentException("Duplicate HTTP write tool name: " + config.name());
                }
                return new Binding(new HttpWriteTool(config, credentialProvider), config);
            })
            .toList();
    }

    @Override
    public List<WriteTool> toolsFor(RuntimeRequest request) {
        Objects.requireNonNull(request, "request");
        return bindings.stream()
            .filter(binding -> binding.matches(request))
            .map(binding -> (WriteTool) binding.httpTool())
            .toList();
    }

    private record Binding(HttpWriteTool httpTool, HttpWriteToolConfig config) {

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
}
