package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.protocol.ToolCallAuditView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only connector tool-call audit for principals with the {@code auditor}
 * role. Scope always comes from the authenticated token.
 */
@RestController
@RequestMapping("/v1/audit")
public class AuditController {

    private final RequestAuthentication authentication;
    private final ToolCallAuditService audit;

    public AuditController(RequestAuthentication authentication, ToolCallAuditService audit) {
        this.authentication = authentication;
        this.audit = audit;
    }

    @GetMapping("/tool-calls")
    public List<ToolCallAuditView> toolCalls(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "limit", required = false) Integer limit
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return audit.list(principal, limit).stream().map(ApiViews::toolCallAudit).toList();
    }
}
