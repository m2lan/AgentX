package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AuditSiemRuntimeStatusView;
import com.agentx.platform.protocol.AuditSiemScheduleView;
import com.agentx.platform.server.audit.AuditSiemScheduler;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void reportsSafeScheduleConfigurationAndAdminGuard() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
            "agentx.audit.siem.enabled", "true",
            "agentx.audit.siem.schedule.enabled", "true",
            "agentx.audit.siem.schedule.interval-ms", "30000",
            "agentx.audit.siem.max-rows", "25",
            "agentx.audit.siem.request-timeout-ms", "2500",
            "agentx.audit.siem.url", "https://siem.example.invalid/hook",
            "agentx.audit.siem.schedule.tenant-id", "tenant-a",
            "agentx.audit.siem.schedule.workspace-id", "workspace-a",
            "agentx.audit.siem.schedule.agent-id", "agent-a")));
        AuditSiemRuntimeController controller = new AuditSiemRuntimeController(
            new AdminKeyVerifier(ADMIN_KEY), environment,
            new StaticListableBeanFactory().getBeanProvider(AuditSiemScheduler.class));

        AuditSiemScheduleView view = controller.schedule(ADMIN_KEY);
        assertTrue(view.enabled());
        assertTrue(view.scheduleEnabled());
        assertEquals(30000L, view.intervalMs());
        assertEquals(25, view.maxRows());
        assertEquals(2500L, view.requestTimeoutMs());
        assertTrue(view.webhookUrlConfigured());
        assertTrue(view.tenantConfigured());
        assertTrue(view.workspaceConfigured());
        assertTrue(view.agentConfigured());
        assertFalse(view.schedulerPresent());

        AuditSiemScheduleView defaults = new AuditSiemRuntimeController(
            new AdminKeyVerifier(ADMIN_KEY), new StandardEnvironment(),
            new StaticListableBeanFactory().getBeanProvider(AuditSiemScheduler.class))
            .schedule(ADMIN_KEY);
        assertFalse(defaults.enabled());
        assertEquals(60000L, defaults.intervalMs());
        assertEquals(1000, defaults.maxRows());
        assertEquals(5000L, defaults.requestTimeoutMs());
        assertFalse(defaults.webhookUrlConfigured());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.schedule(null)).code());
    }
}
