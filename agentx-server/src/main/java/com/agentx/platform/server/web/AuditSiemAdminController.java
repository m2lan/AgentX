package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AuditSiemAdminView;
import com.agentx.platform.protocol.AuditSiemReplayView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * Admin-only operational controls for the optional SIEM scheduler. It never
 * returns webhook configuration, tokens or audit rows. A reset only clears the
 * forward cursor; it never delivers in the request thread and may cause
 * duplicate metadata on later scheduler ticks.
 */
@RestController
@RequestMapping("/v1/admin/audit/siem")
public class AuditSiemAdminController {

    private final AdminKeyVerifier adminKeys;
    private final AuditSiemCursorStore cursors;
    private final Environment environment;
    private final Clock clock;

    public AuditSiemAdminController(
        AdminKeyVerifier adminKeys,
        AuditSiemCursorStore cursors,
        Environment environment,
        Clock clock
    ) {
        this.adminKeys = adminKeys;
        this.cursors = cursors;
        this.environment = environment;
        this.clock = clock;
    }

    @GetMapping
    public AuditSiemAdminView status(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        Instant now = clock.instant();
        Optional<AuditSiemCursorStore.CursorStatus> status = cursors.status();
        return new AuditSiemAdminView(
            environment.getProperty("agentx.audit.siem.enabled", Boolean.class, false),
            environment.getProperty("agentx.audit.siem.schedule.enabled", Boolean.class, false),
            status.map(value -> value.cursorToken() != null).orElse(false),
            status.map(value -> value.lockedUntil() != null
                && value.lockedUntil().isAfter(now)).orElse(false),
            status.map(AuditSiemCursorStore.CursorStatus::lockedUntil).orElse(null),
            status.map(AuditSiemCursorStore.CursorStatus::updatedAt).orElse(null)
        );
    }

    /**
     * Clears cursor and lease only when no live lease exists; a later
     * scheduler tick replays forward from the beginning (delivery is at least
     * once and may duplicate rows). 409 means another scheduler owns the lease.
     */
    @PostMapping("/replay")
    public AuditSiemReplayView replay(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        if (!cursors.reset(clock.instant())) {
            throw new PlatformException(
                PlatformException.Code.CONFLICT,
                "SIEM scheduler lease is active; retry after it expires");
        }
        return new AuditSiemReplayView(true);
    }
}
