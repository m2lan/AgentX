package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AuditSiemDeliveryView;
import com.agentx.platform.server.audit.AuditSiemDeliveryService;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/**
 * Manual, auditor-authorized push of one bounded audit page to the configured
 * SIEM webhook. This endpoint exposes no script/config/token data and never
 * adds fields beyond the existing public audit view.
 */
@RestController
@RequestMapping("/v1/audit/tool-calls")
@ConditionalOnProperty(prefix = "agentx.audit.siem", name = "enabled", havingValue = "true")
public class AuditSiemController {

    private final RequestAuthentication authentication;
    private final AuditSiemDeliveryService delivery;

    public AuditSiemController(
        RequestAuthentication authentication,
        AuditSiemDeliveryService delivery
    ) {
        this.authentication = authentication;
        this.delivery = delivery;
    }

    @PostMapping("/deliver")
    public ResponseEntity<AuditSiemDeliveryView> deliver(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "eventType", required = false) String eventType,
        @RequestParam(name = "from", required = false) String from,
        @RequestParam(name = "to", required = false) String to,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        AuditSiemDeliveryService.DeliveryResult result = delivery.deliver(
            principal,
            new ToolCallAuditQuery(
                runId,
                externalUserId,
                toolName,
                eventType,
                instant("from", from),
                instant("to", to),
                cursor,
                null
            )
        );
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (result.nextCursor() != null) {
            response.header(AuditController.NEXT_CURSOR_HEADER, result.nextCursor());
        }
        return response.body(new AuditSiemDeliveryView(true, result.rows()));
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
