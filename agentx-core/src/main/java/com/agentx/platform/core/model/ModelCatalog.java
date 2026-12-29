package com.agentx.platform.core.model;

import java.util.List;
import java.util.Optional;

/**
 * Read-only list of server-configured model references. It exposes no endpoint
 * or credential data to callers.
 */
public interface ModelCatalog {

    List<ModelOption> options();

    default Optional<ModelOption> find(String ref) {
        return options().stream()
            .filter(option -> option.ref().equals(ref))
            .findFirst();
    }
}
