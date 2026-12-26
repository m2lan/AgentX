package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AdminKeyRingView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminKeyRingControllerTest {

    @Test
    void returnsCountsOnlyAndRequiresAdmin() {
        AdminKeyVerifier verifier = new AdminKeyVerifier(
            "test-admin-key-for-ring-status-0001",
            "test-admin-key-for-ring-status-0002,test-admin-key-for-ring-status-0003");
        AdminKeyRingController controller = new AdminKeyRingController(verifier);

        AdminKeyRingView view = controller.get("test-admin-key-for-ring-status-0001");
        assertEquals(3, view.acceptedKeyCount());
        assertEquals(2, view.verificationKeyCount());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.get(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.get("test-admin-key-for-ring-status-9999")).code());
    }
}
