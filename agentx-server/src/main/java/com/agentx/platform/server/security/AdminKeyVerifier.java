package com.agentx.platform.server.security;

import com.agentx.platform.core.error.PlatformException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Bootstrap admin credential for the first API. Production should replace it
 * with the platform's operator identity/authorization mechanism.
 */
@Component
public class AdminKeyVerifier {

    private final byte[] expectedDigest;

    public AdminKeyVerifier(@Value("${agentx.security.admin-key}") String adminKey) {
        if (adminKey == null || adminKey.length() < 24) {
            throw new IllegalArgumentException("agentx.security.admin-key must contain at least 24 characters");
        }
        this.expectedDigest = digest(adminKey);
    }

    public void requireValid(String candidate) {
        if (candidate == null || candidate.isEmpty()) {
            throw PlatformException.unauthenticated("Missing admin credential");
        }
        if (!MessageDigest.isEqual(expectedDigest, digest(candidate))) {
            throw PlatformException.unauthenticated("Invalid admin credential");
        }
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
