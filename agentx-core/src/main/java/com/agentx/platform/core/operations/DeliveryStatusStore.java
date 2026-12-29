package com.agentx.platform.core.operations;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Durable delivery health port backed by V22 {@code agentx_delivery_status}.
 * Deliveries of the SIEM webhook are scoped to the tenant/workspace of the
 * delivered audit rows; the global alert webhook uses the fixed
 * {@link #SYSTEM_TENANT}/{@link #SYSTEM_WORKSPACE} scope.
 */
public interface DeliveryStatusStore {

    String CHANNEL_SIEM = "siem";
    String CHANNEL_ALERT_WEBHOOK = "alert_webhook";
    String SYSTEM_TENANT = "*";
    String SYSTEM_WORKSPACE = "*";
    Set<String> CHANNELS = Set.of(CHANNEL_SIEM, CHANNEL_ALERT_WEBHOOK);

    void recordSuccess(String channel, String tenantId, String workspaceId, Instant at);

    void recordFailure(
        String channel,
        String tenantId,
        String workspaceId,
        Instant at,
        DeliveryErrorCode errorCode
    );

    Optional<DeliveryStatus> find(String channel, String tenantId, String workspaceId);

    List<DeliveryStatus> listByScope(String tenantId, String workspaceId);
}
