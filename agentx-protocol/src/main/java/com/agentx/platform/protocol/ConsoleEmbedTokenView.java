package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Short-lived embed token for a restricted console debug or approver identity.
 * It is never an administrator key and carries no platform-admin capability.
 */
public record ConsoleEmbedTokenView(
    String token,
    Instant expiresAt,
    String externalUserId
) {
}
