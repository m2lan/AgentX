package com.agentx.platform.protocol;

/**
 * Admin-only count-only metadata for the admin key verification ring. Never
 * contains key material, key ids, token or verification results.
 */
public record AdminKeyRingView(
    int acceptedKeyCount,
    int verificationKeyCount
) {
}
