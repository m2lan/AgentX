package com.agentx.platform.server.web;

import com.agentx.platform.protocol.OperationsOverviewView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import com.agentx.platform.server.operations.OperationsOverviewService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only console operations overview. Any authenticated console admin role
 * may read it; the tenant/workspace scope comes exclusively from the
 * server-side session and query parameters are never consulted.
 */
@RestController
@RequestMapping("/console/api/operations")
public class ConsoleOperationsController {

    private final ConsoleSessionService sessions;
    private final OperationsOverviewService overview;

    public ConsoleOperationsController(
        ConsoleSessionService sessions,
        OperationsOverviewService overview
    ) {
        this.sessions = sessions;
        this.overview = overview;
    }

    @GetMapping("/overview")
    public OperationsOverviewView overview(HttpServletRequest request) {
        AdminSession session = sessions.requireAdmin(request, null, false);
        return overview.overview(session.tenantId(), session.workspaceId());
    }
}
