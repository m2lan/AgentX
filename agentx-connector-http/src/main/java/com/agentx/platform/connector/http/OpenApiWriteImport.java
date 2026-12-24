package com.agentx.platform.connector.http;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Administrator-supplied options for importing explicit write operations from
 * an OpenAPI document. The allowed operation ids, base URL override, static
 * headers, idempotency header and tenant/workspace/agent/user/role scopes are
 * configuration, not values the model can supply.
 *
 * <p>This is separate from {@link OpenApiReadOnlyImport} so a read-only import
 * can never be turned into a write import by changing a field.</p>
 */
public record OpenApiWriteImport(
    String source,
    Set<String> allowedOperationIds,
    URI baseUriOverride,
    Map<String, String> headers,
    String idempotencyHeader,
    String credentialHeader,
    Set<String> allowedTenants,
    Set<String> allowedWorkspaces,
    Set<String> allowedAgents,
    Set<String> allowedUsers,
    Set<String> allowedRoles,
    Duration connectTimeout,
    Duration requestTimeout,
    int maxResponseBytes
) {

    public OpenApiWriteImport {
        allowedOperationIds = allowedOperationIds == null
            ? Set.of()
            : Collections.unmodifiableSet(new LinkedHashSet<>(allowedOperationIds));
        headers = headers == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        idempotencyHeader = idempotencyHeader == null
            ? "Idempotency-Key" : idempotencyHeader.trim();
        allowedTenants = immutableSet(allowedTenants);
        allowedWorkspaces = immutableSet(allowedWorkspaces);
        allowedAgents = immutableSet(allowedAgents);
        allowedUsers = immutableSet(allowedUsers);
        allowedRoles = immutableSet(allowedRoles);
    }

    private static Set<String> immutableSet(Set<String> values) {
        return values == null
            ? Set.of()
            : Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }
}
