package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.ToolCallAuditPage;
import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ToolCallAuditView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * Read-only connector tool-call audit for principals with the {@code auditor}
 * role. Scope always comes from the authenticated token.
 */
@RestController
@RequestMapping("/v1/audit")
public class AuditController {

    public static final String NEXT_CURSOR_HEADER = "X-AgentX-Audit-Next-Cursor";

    private final RequestAuthentication authentication;
    private final ToolCallAuditService audit;

    public AuditController(RequestAuthentication authentication, ToolCallAuditService audit) {
        this.authentication = authentication;
        this.audit = audit;
    }

    @GetMapping("/tool-calls")
    public ResponseEntity<List<ToolCallAuditView>> toolCalls(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "eventType", required = false) String eventType,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        ToolCallAuditPage page = audit.page(principal, new ToolCallAuditQuery(
            runId,
            externalUserId,
            toolName,
            eventType,
            instant("from", from),
            instant("to", to),
            cursor,
            limit
        ));
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream().map(ApiViews::toolCallAudit).toList());
    }

    private static Instant instant(String parameter, String value) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException exception) {
            throw PlatformException.invalid(
                parameter + " must be an ISO-8601 date-time with offset");
        }
    }
}
