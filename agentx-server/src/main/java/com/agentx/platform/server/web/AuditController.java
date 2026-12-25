package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.ToolCallAuditPage;
import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.audit.ToolCallAuditSummary;
import com.agentx.platform.core.audit.ToolCallAuditSummaryQuery;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ToolCallAuditView;
import com.agentx.platform.protocol.ToolCallAuditSummaryView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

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
    private final ObjectMapper json;

    public AuditController(
        RequestAuthentication authentication,
        ToolCallAuditService audit,
        ObjectMapper json
    ) {
        this.authentication = authentication;
        this.audit = audit;
        this.json = json;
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
        ToolCallAuditPage page = audit.page(
            principal, query(limit, runId, externalUserId, toolName, eventType, from, to, cursor));
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream().map(ApiViews::toolCallAudit).toList());
    }

    @GetMapping("/tool-calls/summary")
    public ToolCallAuditSummaryView toolCallSummary(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "eventType", required = false) String eventType,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        ToolCallAuditSummary summary = audit.summary(
            principal,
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

    @GetMapping("/tool-calls/export")
    public ResponseEntity<byte[]> exportToolCalls(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "maxRows", required = false) Integer maxRows,
        @RequestParam(name = "format", required = false) String format,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "eventType", required = false) String eventType,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        ToolCallAuditPage page = audit.export(
            principal,
            query(null, runId, externalUserId, toolName, eventType, from, to, cursor),
            maxRows
        );
        AuditExportFormat exportFormat = AuditExportFormat.parse(format);
        byte[] body = switch (exportFormat) {
            case CSV -> AuditExportWriter.csv(page.items());
            case JSONL -> AuditExportWriter.jsonl(page.items(), json);
        };
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(exportFormat.contentType()))
            .header(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + exportFormat.filename() + "\"")
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("X-Content-Type-Options", "nosniff");
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(body);
    }

    private static ToolCallAuditQuery query(
        Integer limit,
        String runId,
        String externalUserId,
        String toolName,
        String eventType,
        String from,
        String to,
        String cursor
    ) {
        return new ToolCallAuditQuery(
            runId,
            externalUserId,
            toolName,
            eventType,
            instant("from", from),
            instant("to", to),
            cursor,
            limit
        );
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
