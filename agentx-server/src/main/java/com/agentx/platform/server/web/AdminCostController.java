package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ModelCostReportView;
import com.agentx.platform.server.observability.ModelCostReportingService;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * Admin-only read-only cost report over recorded model.cost events. No
 * provider invoice upload, user-level attribution or mutable billing ledger.
 */
@RestController
@RequestMapping("/v1/admin/costs")
public class AdminCostController {

    private final AdminKeyVerifier adminKeys;
    private final ModelCostReportingService reports;

    public AdminCostController(
        AdminKeyVerifier adminKeys,
        ModelCostReportingService reports
    ) {
        this.adminKeys = adminKeys;
        this.reports = reports;
    }

    @GetMapping("/summary")
    public ModelCostReportView summary(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to
    ) {
        adminKeys.requireValid(adminKey);
        if (from == null || from.isBlank() || to == null || to.isBlank()) {
            throw PlatformException.invalid(
                "from and to must be ISO-8601 instants (UTC, e.g. 2026-12-26T00:00:00Z)");
        }
        try {
            return reports.report(Instant.parse(from), Instant.parse(to));
        } catch (DateTimeParseException invalid) {
            throw PlatformException.invalid(
                "from and to must be ISO-8601 instants (UTC, e.g. 2026-12-26T00:00:00Z)");
        }
    }
}
