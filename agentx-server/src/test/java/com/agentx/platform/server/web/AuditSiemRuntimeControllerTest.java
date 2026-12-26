package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AuditSiemRuntimeStatusView;
import com.agentx.platform.server.audit.AuditSiemScheduler;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.StandardEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuditSiemRuntimeControllerTest {

    private static final String ADMIN_KEY = "agentx-admin-test-key-0123456789";

    @Test
    void requiresAdminAndReportsDisabledSchedulerWithoutError() {
        AuditSiemRuntimeController controller = new AuditSiemRuntimeController(
            new AdminKeyVerifier(ADMIN_KEY),
            new StandardEnvironment(),
            new StaticListableBeanFactory().getBeanProvider(AuditSiemScheduler.class));

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.runtime(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.runtime(ADMIN_KEY + "-wrong")).code());
        AuditSiemRuntimeStatusView view = controller.runtime(ADMIN_KEY);
        assertFalse(view.scheduleEnabled());
        assertFalse(view.schedulerPresent());
        assertNull(view.lastAttemptAt());
        assertNull(view.lastError());
        assertEquals(0, view.lastRows());
        assertFalse(view.lastLeaseSkipped());
    }
}
