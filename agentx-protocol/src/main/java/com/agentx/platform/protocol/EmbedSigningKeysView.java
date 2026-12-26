package com.agentx.platform.protocol;

import java.util.List;

/**
 * Admin-only key-ring metadata for embed-token signing rotation. Key ids are
 * public token metadata; secret bytes are never included.
 */
public record EmbedSigningKeysView(
    String activeKeyId,
    List<String> verificationKeyIds
) {
}
