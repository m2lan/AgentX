package com.agentx.platform.server.web;

import com.agentx.platform.protocol.AdminHealthView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;

/**
 * Admin-only aggregate readiness probe combining database reachability and the
 * packaging version. It is not an unauthenticated liveness endpoint or an SLA.
 */
@RestController
@RequestMapping("/v1/admin/health")
public class AdminHealthController {

    private final AdminKeyVerifier adminKeys;
    private final DataSource dataSource;
    private final Clock clock;

    public AdminHealthController(
        AdminKeyVerifier adminKeys,
        DataSource dataSource,
        Clock clock
    ) {
        this.adminKeys = adminKeys;
        this.dataSource = dataSource;
        this.clock = clock;
    }

    @GetMapping
    public ResponseEntity<AdminHealthView> health(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean reachable = AdminDatabaseHealthController.probe(dataSource);
        Instant checkedAt = clock.instant();
        return ResponseEntity
            .status(reachable ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
            .body(new AdminHealthView(
                reachable,
                ApplicationBuildInfo.version(),
                checkedAt));
    }
}
