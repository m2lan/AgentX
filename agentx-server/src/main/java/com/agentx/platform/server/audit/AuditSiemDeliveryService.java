package com.agentx.platform.server.audit;

import com.agentx.platform.core.audit.ToolCallAuditPage;
import com.agentx.platform.core.audit.ToolCallAuditQuery;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.server.web.AuditExportWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Objects;

/**
 * Pushes one bounded page of the same metadata-only audit view exposed by the
 * export endpoint to an administrator-configured SIEM webhook.
 *
 * <p>Caller authentication, the auditor role, token scope, filters and cursor
 * are all enforced by {@link ToolCallAuditService#export}. The target URL and
 * optional bearer token come only from local configuration. There is no
 * automatic scheduler or durable delivery cursor: the caller repeats the
 * request with the returned next cursor. A non-2xx response or transport
 * failure is a fixed internal error and is never retried implicitly.</p>
 */
public final class AuditSiemDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(AuditSiemDeliveryService.class);

    private final ToolCallAuditService audit;
    private final AuditSiemSettings settings;
    private final ObjectMapper json;
    private final HttpClient http;

    public AuditSiemDeliveryService(
        ToolCallAuditService audit,
        AuditSiemSettings settings,
        ObjectMapper json
    ) {
        this.audit = Objects.requireNonNull(audit, "audit");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.json = Objects.requireNonNull(json, "json");
        this.http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(settings.requestTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    public DeliveryResult deliver(Principal actor, ToolCallAuditQuery query) {
        ToolCallAuditPage page = audit.export(actor, query, settings.maxRows());
        int rows = deliverPage(page.items());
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
        Objects.requireNonNull(items, "items");
        if (items.isEmpty()) {
            return 0;
        }
        byte[] payload = AuditExportWriter.jsonl(items, json);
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
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw PlatformException.internal("Audit SIEM delivery failed", null);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("Audit SIEM delivery interrupted");
            throw PlatformException.internal("Audit SIEM delivery failed", null);
        } catch (IOException failure) {
            log.warn("Audit SIEM delivery failed ({})", failure.getClass().getSimpleName());
            throw PlatformException.internal("Audit SIEM delivery failed", null);
        }
        return items.size();
    }

    public record DeliveryResult(int rows, String nextCursor) {
    }
}
