package com.agentx.platform.server.web;

import com.agentx.platform.protocol.ApplicationInfoView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Admin-only read-only application build/runtime information.
 */
@RestController
@RequestMapping("/v1/admin")
public class AdminApplicationInfoController {

    private final AdminKeyVerifier adminKeys;
    private final Clock clock;
    private final String version;
    private final String javaVersion;
    private final Instant startedAt;

    @Autowired
    public AdminApplicationInfoController(AdminKeyVerifier adminKeys, Clock clock) {
        this(
            adminKeys,
            clock,
            implementationVersion(),
            System.getProperty("java.version", "unknown"),
            clock.instant());
    }

    AdminApplicationInfoController(
        AdminKeyVerifier adminKeys,
        Clock clock,
        String version,
        String javaVersion,
        Instant startedAt
    ) {
        this.adminKeys = Objects.requireNonNull(adminKeys, "adminKeys");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.version = Objects.requireNonNull(version, "version");
        this.javaVersion = Objects.requireNonNull(javaVersion, "javaVersion");
        this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
    }

    @GetMapping("/info")
    public ApplicationInfoView info(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        Instant checkedAt = clock.instant();
        long uptimeSeconds = Math.max(0, Duration.between(startedAt, checkedAt).getSeconds());
        return new ApplicationInfoView(
            version,
            javaVersion,
            startedAt,
            uptimeSeconds,
            checkedAt);
    }

    private static String implementationVersion() {
        Package applicationPackage = AdminApplicationInfoController.class.getPackage();
        String version = applicationPackage == null
            ? null
            : applicationPackage.getImplementationVersion();
        return version == null || version.isBlank() ? "unknown" : version;
    }
}
