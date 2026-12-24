package com.agentx.platform.core.auth;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * One named HMAC-SHA256 signing key for embed tokens.
 *
 * <p>Key ids are public token metadata and must be safe to include in the token
 * format. Secret bytes are never included in {@link #toString()}.</p>
 */
public final class SigningKey {

    private static final Pattern KEY_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,31}$");

    private final String keyId;
    private final byte[] secret;

    public SigningKey(String keyId, String secret) {
        if (keyId == null || !KEY_ID.matcher(keyId).matches()) {
            throw new IllegalArgumentException(
                "signing key id must start with an alphanumeric character and contain at most "
                    + "32 characters from [A-Za-z0-9_-]");
        }
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException(
                "agentx.security.signing-secret must contain at least 32 UTF-8 bytes");
        }
        this.keyId = keyId;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String keyId() {
        return keyId;
    }

    byte[] secretBytes() {
        return secret.clone();
    }

    @Override
    public String toString() {
        return "SigningKey[id=" + keyId + "]";
    }
}
