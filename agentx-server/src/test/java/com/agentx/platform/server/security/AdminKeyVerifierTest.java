package com.agentx.platform.server.security;

import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminKeyVerifierTest {

    private static final String ACTIVE = "admin-key-rotation-primary-0001";
    private static final String OLD = "admin-key-rotation-previous-0002";

    @Test
    void acceptsActiveAndVerificationKeysAndCanRevokeAnOldKey() {
        AdminKeyVerifier rotating = new AdminKeyVerifier(ACTIVE, OLD);
        assertDoesNotThrow(() -> rotating.requireValid(ACTIVE));
        assertDoesNotThrow(() -> rotating.requireValid(OLD));
        PlatformException unknown = assertThrows(PlatformException.class,
            () -> rotating.requireValid("admin-key-rotation-unknown-0003"));
        assertEquals(PlatformException.Code.UNAUTHENTICATED, unknown.code());
        assertEquals("Invalid admin credential", unknown.getMessage());

        AdminKeyVerifier revoked = new AdminKeyVerifier(ACTIVE, "");
        assertDoesNotThrow(() -> revoked.requireValid(ACTIVE));
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> revoked.requireValid(OLD)).code());

        assertThrows(IllegalArgumentException.class,
            () -> new AdminKeyVerifier(ACTIVE, "too-short"));
        assertThrows(IllegalArgumentException.class,
            () -> new AdminKeyVerifier(ACTIVE, ACTIVE));
    }
}
