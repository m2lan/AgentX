package com.agentx.platform.protocol;

import java.time.Instant;

public record EmbedTokenResponse(
    String token,
    String tokenType,
    Instant expiresAt
) {
}
