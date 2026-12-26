package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAuditPage;
import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.ToolCallAuditSummary;
import com.agentx.platform.core.audit.ToolCallAuditSummaryQuery;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ToolCallAuditView;
import com.agentx.platform.protocol.ToolCallAuditSummaryView;
import com.agentx.platform.server.security.AdminKeyVerifier;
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
 * Admin-only global tool-call lifecycle metadata and aggregate. It returns
 * only event metadata or counts and never arguments, results, error text or
 * model content.
 */
@RestController
@RequestMapping("/v1/admin/audit/tool-calls")
public class AdminAuditSummaryController {

    private final AdminKeyVerifier adminKeys;
    private final ToolCallAuditService audit;

    public AdminAuditSummaryController(
        AdminKeyVerifier adminKeys,
        ToolCallAuditService audit
    ) {
        this.adminKeys = adminKeys;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<List<ToolCallAuditView>> toolCalls(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "eventType", required = false) String eventType,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        adminKeys.requireValid(adminKey);
        ToolCallAuditPage page = audit.pageAll(
            new ToolCallAuditQuery(
                runId,
                externalUserId,
                toolName,
                eventType,
                instant("from", from),
                instant("to", to),
                cursor,
                limit
            )
        );
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(AuditController.NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream().map(ApiViews::toolCallAudit).toList());
    }

    @GetMapping("/summary")
    public ToolCallAuditSummaryView summary(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "eventType", required = false) String eventType,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to
    ) {
        adminKeys.requireValid(adminKey);
        ToolCallAuditSummary summary = audit.summaryAll(
            new ToolCallAuditSummaryQuery(
                runId,
                externalUserId,
                toolName,
                eventType,
                instant("from", from),
                instant("to", to)
            )
        );
        return ApiViews.toolCallAuditSummary(summary);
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
