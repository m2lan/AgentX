package com.agentx.platform.server.web;

import com.agentx.platform.protocol.AuditSiemRuntimeStatusView;
import com.agentx.platform.protocol.AuditSiemScheduleView;
import com.agentx.platform.server.config.AuditSiemProperties;
import com.agentx.platform.server.audit.AuditSiemRuntimeStatus;
import com.agentx.platform.server.audit.AuditSiemScheduler;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only read-only visibility for the optional SIEM scheduler's latest
 * in-memory tick. It never executes a tick, calls the webhook or exposes
 * webhook/audit-row content.
 */
@RestController
@RequestMapping("/v1/admin/audit/siem")
public class AuditSiemRuntimeController {

    private final AdminKeyVerifier adminKeys;
    private final Environment environment;
    private final ObjectProvider<AuditSiemScheduler> schedulers;

    public AuditSiemRuntimeController(
        AdminKeyVerifier adminKeys,
        Environment environment,
        ObjectProvider<AuditSiemScheduler> schedulers
    ) {
        this.adminKeys = adminKeys;
        this.environment = environment;
        this.schedulers = schedulers;
    }

    @GetMapping("/runtime")
    public AuditSiemRuntimeStatusView runtime(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean scheduleEnabled = environment.getProperty(
            "agentx.audit.siem.schedule.enabled", Boolean.class, false);
        AuditSiemScheduler scheduler = schedulers.getIfAvailable();
        if (scheduler == null) {
            return new AuditSiemRuntimeStatusView(
                scheduleEnabled, false, null, null, null, null, 0, false);
        }
        AuditSiemRuntimeStatus status = scheduler.runtimeStatus();
        return new AuditSiemRuntimeStatusView(
            scheduleEnabled,
            true,
            status.lastAttemptAt(),
            status.lastSuccessAt(),
            status.lastFailureAt(),
            status.lastError(),
            status.lastRows(),
            status.lastLeaseSkipped()
        );
    }

    @GetMapping("/schedule")
    public AuditSiemScheduleView schedule(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        AuditSiemProperties defaults = new AuditSiemProperties();
        return new AuditSiemScheduleView(
            environment.getProperty(
                "agentx.audit.siem.enabled", Boolean.class, false),
            environment.getProperty(
                "agentx.audit.siem.schedule.enabled", Boolean.class, false),
            environment.getProperty(
                "agentx.audit.siem.schedule.interval-ms", Long.class,
                defaults.getSchedule().getIntervalMs()),
            environment.getProperty(
                "agentx.audit.siem.max-rows", Integer.class, defaults.getMaxRows()),
            environment.getProperty(
                "agentx.audit.siem.request-timeout-ms", Long.class,
                defaults.getRequestTimeoutMs()),
            configured(environment.getProperty("agentx.audit.siem.url")),
            configured(environment.getProperty("agentx.audit.siem.schedule.tenant-id")),
            configured(environment.getProperty("agentx.audit.siem.schedule.workspace-id")),
            configured(environment.getProperty("agentx.audit.siem.schedule.agent-id")),
            schedulers.getIfAvailable() != null
        );
    }

    private static boolean configured(String value) {
        return value != null && !value.isBlank();
    }
}
