package com.agentx.platform.server.audit;

import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditPage;
import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.operations.DeliveryErrorCode;
import com.agentx.platform.core.operations.DeliveryStatusStore;
import com.agentx.platform.server.web.AuditExportWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Pushes one bounded page of the same metadata-only audit view exposed by the
 * export endpoint to an administrator-configured SIEM webhook.
 *
 * <p>Caller authentication, the auditor role, token scope, filters and cursor
 * are all enforced by {@link ToolCallAuditService#export}. The target URL and
 * optional bearer token come only from local configuration. Manual and
 * scheduled deliveries share {@link #deliverPage(List)} semantics; a non-2xx
 * response or transport failure is a fixed internal error and is never retried
 * implicitly. Each real attempt records only timestamps, a fixed outcome and a
 * fixed error code in {@link DeliveryStatusStore}; URLs, tokens and upstream
 * response bodies are never stored.</p>
 */
public final class AuditSiemDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(AuditSiemDeliveryService.class);

    private final ToolCallAuditService audit;
    private final AuditSiemSettings settings;
    private final ObjectMapper json;
    private final HttpClient http;
    private final DeliveryStatusStore statuses;
    private final Clock clock;

    public AuditSiemDeliveryService(
        ToolCallAuditService audit,
        AuditSiemSettings settings,
        ObjectMapper json
    ) {
        this(audit, settings, json, null, Clock.systemUTC());
    }

    public AuditSiemDeliveryService(
        ToolCallAuditService audit,
        AuditSiemSettings settings,
        ObjectMapper json,
        DeliveryStatusStore statuses,
        Clock clock
    ) {
        this.audit = Objects.requireNonNull(audit, "audit");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.json = Objects.requireNonNull(json, "json");
        this.statuses = statuses;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(settings.requestTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    public DeliveryResult deliver(Principal actor, ToolCallAuditQuery query) {
        ToolCallAuditPage page = audit.export(actor, query, settings.maxRows());
        int rows = deliverPage(actor.tenantId(), actor.workspaceId(), page.items());
        return new DeliveryResult(rows, page.nextCursor());
    }

    /**
     * Delivers an already-read bounded page. This is used by the internal
     * forward scheduler so the same JSONL/HTTP failure semantics apply to
     * both manual and automatic delivery. Empty pages never contact the sink.
     *
     * @return the number of delivered rows
     */
    public int deliverPage(List<ToolCallAudit> items) {
        return deliverPage(null, null, items);
    }

    /**
     * Scope-aware variant used by manual and scheduled delivery so the durable
     * status row is attributed to the delivered audit scope.
     */
    public int deliverPage(String tenantId, String workspaceId, List<ToolCallAudit> items) {
        Objects.requireNonNull(items, "items");
        if (items.isEmpty()) {
            return 0;
        }
        byte[] payload;
        try {
            payload = AuditExportWriter.jsonl(items, json);
        } catch (RuntimeException failure) {
            recordFailure(tenantId, workspaceId, DeliveryErrorCode.INTERNAL_ERROR);
            throw PlatformException.internal("Audit SIEM delivery failed", null);
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(settings.url())
            .timeout(settings.requestTimeout())
            .header("Content-Type", "application/x-ndjson")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(payload));
        if (settings.bearerToken() != null) {
            request.header("Authorization", "Bearer " + settings.bearerToken());
        }
        try {
            HttpResponse<Void> response =
                http.send(request.build(), HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                recordFailure(tenantId, workspaceId, classifyHttpStatus(status));
                throw PlatformException.internal("Audit SIEM delivery failed", null);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            recordFailure(tenantId, workspaceId, DeliveryErrorCode.NETWORK_ERROR);
            log.warn("Audit SIEM delivery interrupted");
            throw PlatformException.internal("Audit SIEM delivery failed", null);
        } catch (IOException failure) {
            recordFailure(tenantId, workspaceId, classifyTransport(failure));
            log.warn("Audit SIEM delivery failed ({})", failure.getClass().getSimpleName());
            throw PlatformException.internal("Audit SIEM delivery failed", null);
        }
        recordSuccess(tenantId, workspaceId);
        return items.size();
    }

    private void recordSuccess(String tenantId, String workspaceId) {
        if (statuses == null || tenantId == null || workspaceId == null) {
            return;
        }
        try {
            Instant now = clock.instant();
            statuses.recordSuccess(
                DeliveryStatusStore.CHANNEL_SIEM, tenantId, workspaceId, now);
        } catch (RuntimeException failure) {
            log.warn("Delivery status update failed");
        }
    }

    private void recordFailure(String tenantId, String workspaceId, DeliveryErrorCode code) {
        if (statuses == null || tenantId == null || workspaceId == null) {
            return;
        }
        try {
            Instant now = clock.instant();
            statuses.recordFailure(
                DeliveryStatusStore.CHANNEL_SIEM, tenantId, workspaceId, now, code);
        } catch (RuntimeException failure) {
            log.warn("Delivery status update failed");
        }
    }

    static DeliveryErrorCode classifyHttpStatus(int status) {
        if (status >= 300 && status < 400) {
            return DeliveryErrorCode.REDIRECT_BLOCKED;
        }
        if (status >= 400 && status < 500) {
            return DeliveryErrorCode.HTTP_4XX;
        }
        if (status >= 500) {
            return DeliveryErrorCode.HTTP_5XX;
        }
        return DeliveryErrorCode.INTERNAL_ERROR;
    }

    static DeliveryErrorCode classifyTransport(IOException failure) {
        if (failure instanceof HttpTimeoutException) {
            return DeliveryErrorCode.TIMEOUT;
        }
        return DeliveryErrorCode.NETWORK_ERROR;
    }

    public record DeliveryResult(int rows, String nextCursor) {
    }
}
