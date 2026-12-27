package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAuditPage;
import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.ToolCallAuditSummary;
import com.agentx.platform.core.audit.ToolCallAuditSummaryQuery;
import com.agentx.platform.core.audit.ToolCallAuditTimeline;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ToolCallAuditView;
import com.agentx.platform.protocol.ToolCallAuditSummaryView;
import com.agentx.platform.protocol.ToolCallAuditTimelineView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
import tools.jackson.databind.ObjectMapper;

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
    private final ObjectMapper json;

    public AdminAuditSummaryController(
        AdminKeyVerifier adminKeys,
        ToolCallAuditService audit,
        ObjectMapper json
    ) {
        this.adminKeys = adminKeys;
        this.audit = audit;
        this.json = json;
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

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportToolCalls(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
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
        adminKeys.requireValid(adminKey);
        ToolCallAuditPage page = audit.exportAll(
            new ToolCallAuditQuery(
                runId,
                externalUserId,
                toolName,
                eventType,
                instant("from", from),
                instant("to", to),
                cursor,
                null
            ),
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
            response.header(AuditController.NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(body);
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

    @GetMapping("/timeline")
    public ToolCallAuditTimelineView timeline(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
        @RequestParam(name = "bucket", required = false) String bucket,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "eventType", required = false) String eventType,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to
    ) {
        adminKeys.requireValid(adminKey);
        ToolCallAuditTimeline timeline = audit.timelineAll(
            new ToolCallAuditSummaryQuery(
                runId,
                externalUserId,
                toolName,
                eventType,
                instant("from", from),
                instant("to", to)
            ),
            bucket
        );
        return ApiViews.toolCallAuditTimeline(timeline);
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
