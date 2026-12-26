package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AuditSiemAdminView;
import com.agentx.platform.protocol.AuditSiemReplayView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditSiemAdminControllerTest {

    private static final String ADMIN_KEY = "siem-admin-test-key-0123456789";
    private static final Instant NOW = Instant.parse("2026-12-26T08:00:00Z");

    @Test
    void statusIsAdminOnlyAndReplayRefusesAnActiveLease() {
        FakeCursorStore store = new FakeCursorStore();
        store.status = Optional.of(new AuditSiemCursorStore.CursorStatus(
            "cursor-1", "owner-a", NOW.plusSeconds(60), NOW));
        AuditSiemAdminController controller = new AuditSiemAdminController(
            new AdminKeyVerifier(ADMIN_KEY), store, new StandardEnvironment(),
            Clock.fixed(NOW, ZoneOffset.UTC));

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.status(null)).code());
        AuditSiemAdminView view = controller.status(ADMIN_KEY);
        assertTrue(view.cursorPresent());
        assertTrue(view.leaseActive());
        assertEquals(NOW.plusSeconds(60), view.leaseUntil());

        store.resetResult = false;
        assertEquals(PlatformException.Code.CONFLICT,
            assertThrows(PlatformException.class, () -> controller.replay(ADMIN_KEY)).code());
        store.resetResult = true;
        assertEquals(new AuditSiemReplayView(true), controller.replay(ADMIN_KEY));
        assertEquals(2, store.resetCalls);
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.replay(null)).code());
    }

    private static final class FakeCursorStore implements AuditSiemCursorStore {
        private Optional<CursorStatus> status = Optional.empty();
        private boolean resetResult = true;
        private int resetCalls;

        @Override
        public Optional<ClaimedCursor> tryClaim(
            String owner, Instant now, Instant leaseUntil
        ) {
            return Optional.empty();
        }

        @Override
        public boolean complete(String owner, String cursorToken, Instant now) {
            return false;
        }

        @Override
        public void release(String owner, Instant now) {
        }

        @Override
        public Optional<CursorStatus> status() {
            return status;
        }

        @Override
        public boolean reset(Instant now) {
            resetCalls++;
            return resetResult;
        }
    }
}
