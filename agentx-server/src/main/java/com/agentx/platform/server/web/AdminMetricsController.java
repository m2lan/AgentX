package com.agentx.platform.server.web;

import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import com.agentx.platform.core.metrics.RuntimeMetricsStore;
import com.agentx.platform.protocol.RuntimeMetricsView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.time.Clock;
import java.time.Instant;

/**
 * Host-backend-only aggregate operational snapshot. It is not a time-series
 * system or Prometheus endpoint; the admin key is never available to CORS.
 */
@RestController
@RequestMapping("/v1/admin")
public class AdminMetricsController {

    private final AdminKeyVerifier adminKeys;
    private final RuntimeMetricsStore metrics;
    private final Clock clock;
    private final Instant startedAt;

    @Autowired
    public AdminMetricsController(
        AdminKeyVerifier adminKeys,
        RuntimeMetricsStore metrics,
        Clock clock
    ) {
        this(adminKeys, metrics, clock, clock.instant());
    }

    AdminMetricsController(
        AdminKeyVerifier adminKeys,
        RuntimeMetricsStore metrics,
        Clock clock,
        Instant startedAt
    ) {
        this.adminKeys = adminKeys;
        this.metrics = metrics;
        this.clock = clock;
        this.startedAt = startedAt;
    }

    @GetMapping("/metrics")
    public RuntimeMetricsView metrics(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        RuntimeMetricsSnapshot snapshot = metrics.snapshot();
        return new RuntimeMetricsView(
            snapshot.runsByStatus(),
            snapshot.toolEventsByType(),
            snapshot.approvalsByStatus(),
            snapshot.sessions(),
            snapshot.runStartsUsedTotal(),
            snapshot.tokensUsedTotal(),
            snapshot.costUsedByCurrency(),
            snapshot.quotaWindowRows(),
            snapshot.oauthConnections(),
            snapshot.oauthStateRows(),
            Instant.now(clock)
        );
    }

    @GetMapping(value = "/metrics/prometheus", produces = "text/plain; version=0.0.4; charset=utf-8")
    public ResponseEntity<String> prometheus(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        RuntimeMetricsSnapshot snapshot = metrics.snapshot();
        String body = RuntimeMetricsPrometheus.render(
            snapshot, Instant.now(clock), ApplicationBuildInfo.version(), startedAt);
        return ResponseEntity.ok()
            .contentType(MediaType.valueOf(RuntimeMetricsPrometheus.contentType()))
            .cacheControl(CacheControl.noStore())
            .body(body);
    }
}
