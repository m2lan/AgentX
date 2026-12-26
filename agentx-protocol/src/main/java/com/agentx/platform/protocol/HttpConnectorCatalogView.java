package com.agentx.platform.protocol;

import java.util.List;

/**
 * Admin-only read-only HTTP connector tool catalog. Contains names only, never
 * URLs, headers, credentials, schemas or scope identifiers.
 */
public record HttpConnectorCatalogView(
    boolean enabled,
    List<String> readToolNames,
    List<String> writeToolNames,
    List<OpenApiSource> readOpenApi,
    List<OpenApiSource> writeOpenApi
) {

    public record OpenApiSource(
        String name,
        List<String> allowedOperationIds
    ) {
    }
}
