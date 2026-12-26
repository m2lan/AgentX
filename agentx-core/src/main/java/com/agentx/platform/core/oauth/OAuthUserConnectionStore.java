package com.agentx.platform.core.oauth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence port for user-authorized OAuth connections and their short-lived
 * authorization states. Scope matching is mandatory in every method.
 */
public interface OAuthUserConnectionStore {

    void insertState(OAuthAuthorizationState state);

    Optional<OAuthAuthorizationState> findState(String state);

    boolean deleteState(String state);

    int deleteExpiredStates(Instant now);

    Optional<OAuthUserConnection> findConnection(
        String provider,
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId
    );

    void saveConnection(OAuthUserConnection connection);

    boolean deleteConnection(
        String provider,
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId
    );

    List<OAuthUserConnection> listConnections(
        String tenantId,
        String workspaceId,
        String agentId,
        String externalUserId
    );

    List<OAuthProviderConnectionCount> countByProvider();
}
