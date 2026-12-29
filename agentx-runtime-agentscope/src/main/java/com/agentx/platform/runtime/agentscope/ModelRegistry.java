package com.agentx.platform.runtime.agentscope;

import io.agentscope.core.model.Model;

import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Server-side registry of configured chat models. References are resolved from
 * the pinned Agent version or the legacy {@code default}; a missing reference
 * fails the Run and never silently falls back to another model.
 */
public final class ModelRegistry {

    public static final String DEFAULT_REF = "default";

    private final Map<String, Registration> registrations;

    public ModelRegistry(Map<String, Registration> registrations) {
        Objects.requireNonNull(registrations, "registrations");
        if (registrations.isEmpty()) {
            throw new IllegalArgumentException("At least one model registration is required");
        }
        Map<String, Registration> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Registration> entry : registrations.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()
                || entry.getValue() == null) {
                throw new IllegalArgumentException("Model registrations require a ref and model");
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        this.registrations = Collections.unmodifiableMap(copy);
    }

    public static ModelRegistry single(Model model, int maxIters, int maxRetries) {
        return new ModelRegistry(Map.of(
            DEFAULT_REF, new Registration(DEFAULT_REF, model, maxIters, maxRetries)));
    }

    /**
     * Resolves a server-configured model reference, failing closed when the
     * version references a model that is no longer configured.
     */
    public Registration require(String ref) {
        String effective = ref == null || ref.isBlank() ? DEFAULT_REF : ref;
        Registration registration = registrations.get(effective);
        if (registration == null) {
            throw new IllegalArgumentException(
                "Agent model reference is not configured: " + effective);
        }
        return registration;
    }

    public Set<String> refs() {
        return registrations.keySet();
    }

    public record Registration(
        String ref,
        Model model,
        int maxIters,
        int maxRetries
    ) {
        public Registration {
            requireText(ref);
            Objects.requireNonNull(model, "model");
            if (maxIters < 1 || maxIters > 50) {
                throw new IllegalArgumentException("maxIters must be between 1 and 50");
            }
            if (maxRetries < 1 || maxRetries > 10) {
                throw new IllegalArgumentException("maxRetries must be between 1 and 10");
            }
        }

        private static void requireText(String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("model ref must not be blank");
            }
        }
    }
}
