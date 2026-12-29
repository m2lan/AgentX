package com.agentx.platform.server.web;

import com.agentx.platform.core.console.AdminAuditEntry;
import com.agentx.platform.core.console.AdminAuditPage;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.protocol.ConsoleAuditEntryView;
import com.agentx.platform.protocol.ConsoleAuditPageView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Scoped read-only console operation log. Auditors and administrators can read
 * their own tenant/workspace; writes are performed only by the server after a
 * successful management operation.
 */
@RestController
@RequestMapping("/console/api/audit")
public class ConsoleAuditController {

    private final ConsoleSessionService sessions;
    private final AdminAuditService audit;

    public ConsoleAuditController(
        ConsoleSessionService sessions,
        AdminAuditService audit
    ) {
        this.sessions = sessions;
        this.audit = audit;
    }

    @GetMapping
    public ConsoleAuditPageView list(
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAuditRead(httpRequest, null, false);
        AdminAuditPage page = audit.list(
            session.tenantId(), session.workspaceId(), limit, cursor);
        return new ConsoleAuditPageView(
            page.items().stream().map(ConsoleAuditController::view).toList(),
            page.nextCursor());
    }

    private static ConsoleAuditEntryView view(AdminAuditEntry entry) {
        List<String> roles = entry.roles().stream().sorted().toList();
        return new ConsoleAuditEntryView(
            entry.auditId(),
            entry.username(),
            entry.tenantId(),
            entry.workspaceId(),
            roles,
            entry.action(),
            entry.targetType(),
            entry.targetId(),
            entry.result(),
            entry.occurredAt());
    }
}
