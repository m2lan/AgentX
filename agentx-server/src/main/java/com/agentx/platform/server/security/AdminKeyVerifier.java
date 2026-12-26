package com.agentx.platform.server.security;

import com.agentx.platform.core.error.PlatformException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Bootstrap admin credential for the first API. Production should replace it
 * with the platform's operator identity/authorization mechanism.
 */
@Component
public class AdminKeyVerifier {

    private final List<byte[]> expectedDigests;

    public AdminKeyVerifier(String adminKey) {
        this(adminKey, "");
    }

    @Autowired
    public AdminKeyVerifier(
        @Value("${agentx.security.admin-key}") String adminKey,
        @Value("${agentx.security.admin-verification-keys:}") String verificationKeys
    ) {
        if (adminKey == null || adminKey.length() < 24) {
            throw new IllegalArgumentException("agentx.security.admin-key must contain at least 24 characters");
        }
        List<String> keys = new ArrayList<>();
        keys.add(adminKey);
        if (verificationKeys != null) {
            for (String configured : verificationKeys.split(",")) {
                String key = configured.trim();
                if (key.isEmpty()) {
                    continue;
                }
                if (key.length() < 24) {
                    throw new IllegalArgumentException(
                        "agentx.security.admin-verification-keys entries must contain at least 24 characters");
                }
                keys.add(key);
            }
        }
        Set<String> distinct = new HashSet<>();
        for (String key : keys) {
            if (!distinct.add(key)) {
                throw new IllegalArgumentException(
                    "agentx.security.admin-verification-keys must not duplicate another admin key");
            }
        }
        this.expectedDigests = keys.stream().map(AdminKeyVerifier::digest).toList();
    }

    public void requireValid(String candidate) {
        if (candidate == null || candidate.isEmpty()) {
            throw PlatformException.unauthenticated("Missing admin credential");
        }
        byte[] supplied = digest(candidate);
        boolean matched = false;
        for (byte[] expected : expectedDigests) {
            matched |= MessageDigest.isEqual(expected, supplied);
        }
        if (!matched) {
            throw PlatformException.unauthenticated("Invalid admin credential");
        }
    }

    /**
     * Number of configured accepted admin keys including the active key.
     */
    public int acceptedKeyCount() {
        return expectedDigests.size();
    }

    /**
     * Number of additional verification-only (old) admin keys.
     */
    public int verificationKeyCount() {
        return expectedDigests.size() - 1;
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
