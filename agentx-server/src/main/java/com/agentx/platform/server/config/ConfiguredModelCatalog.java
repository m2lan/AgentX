package com.agentx.platform.server.config;

import com.agentx.platform.core.model.ModelCatalog;
import com.agentx.platform.core.model.ModelOption;

import java.util.List;
import java.util.Objects;

/**
 * Projects only display metadata from server model configuration. Endpoints,
 * environment variable names and credentials are deliberately not copied.
 */
public final class ConfiguredModelCatalog implements ModelCatalog {

    private final List<ModelOption> options;

    public ConfiguredModelCatalog(AgentModelsProperties properties) {
        Objects.requireNonNull(properties, "properties");
        this.options = properties.normalizedModelRefs().stream()
            .map(ref -> {
                AgentModelsProperties.ModelConfig config = properties.getModels().get(ref);
                String displayName = config == null ? null : config.getDisplayName();
                String description = config == null ? null : config.getDescription();
                if (ref.equals("default")) {
                    displayName = displayName == null || displayName.isBlank()
                        ? "Default model"
                        : displayName;
                    description = description == null || description.isBlank()
                        ? "Server-configured default model"
                        : description;
                }
                return new ModelOption(
                    ref,
                    displayName == null || displayName.isBlank() ? ref : displayName,
                    description == null ? "" : description);
            })
            .toList();
    }

    @Override
    public List<ModelOption> options() {
        return options;
    }
}
