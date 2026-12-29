package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.execution.WriteExecutionStore;
import com.agentx.platform.core.tool.ToolFailureKind;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApprovalExecutionApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "execution", "api", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "execution", "api", "test", "admin", "key", "0123456789", "abcdef");

    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=false",
            "--agentx.approval.require-independent-approver=true",
            "--spring.datasource.url=jdbc:h2:mem:execution_api_test;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        );
        port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void ledgerRequiresRoleScopeAndSupportsKeysetFilters() throws Exception {
        Scope scope = scope();
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String approver = tokens.issue(
            scope.tenant(), scope.workspace(), "carol", scope.agent(), 60,
            List.of("approver")).value();
        String auditor = tokens.issue(
            scope.tenant(), scope.workspace(), "dave", scope.agent(), 60,
            List.of("auditor")).value();
        String owner = tokens.issue(
            scope.tenant(), scope.workspace(), "alice", scope.agent(), 60).value();
        String otherScope = tokens.issue(
            "other-tenant", "other-workspace", "carol", "other-agent", 60,
            List.of("approver")).value();

        Instant now = Instant.now();
        WriteExecutionRecord first = execution(scope, "wxe_a", "apr_a", "create_refund", now);
        WriteExecutionRecord unknown = execution(scope, "wxe_b", "apr_b", "create_refund", now);
        WriteExecutionRecord succeeded = execution(scope, "wxe_c", "apr_c", "create_note", now);
        WriteExecutionRecord foreign = execution(
            new Scope("other-tenant", "other-workspace", "other-agent"),
            "wxe_foreign", "apr_foreign", "create_refund", now);
        store().finish(first.executionId(), WriteExecutionStatus.SUCCEEDED,
            "sha256:aa", null, now.plusSeconds(1));
        store().finish(succeeded.executionId(), WriteExecutionStatus.SUCCEEDED,
            "sha256:cc", null, now.plusSeconds(1));
        store().finish(unknown.executionId(), WriteExecutionStatus.UNKNOWN_OUTCOME,
            null, ToolFailureKind.TIMEOUT, now.plusSeconds(1));

        String path = "/v1/approvals/executions";
        assertEquals(401, send("GET", path, null, null).statusCode());
        assertEquals(403, send("GET", path, owner, null).statusCode());
        HttpResponse<String> list = send("GET", path, approver, null);
        assertEquals(200, list.statusCode(), list.body());
        assertTrue(list.body().contains("\"executionId\":\"wxe_a\""));
        assertTrue(list.body().contains("\"executionId\":\"wxe_b\""));
        assertTrue(list.body().contains("\"executionId\":\"wxe_c\""));
        assertFalse(list.body().contains("wxe_foreign"));
        assertFalse(list.body().contains("arguments"));

        HttpResponse<String> filtered = send(
            "GET", path + "?status=unknown_outcome&toolName=create_refund", approver, null);
        assertEquals(200, filtered.statusCode(), filtered.body());
        JsonNode filteredJson = json.readTree(filtered.body());
        assertEquals(1, filteredJson.get("items").size());
        assertEquals("wxe_b", filteredJson.get("items").get(0).get("executionId").asText());
        assertEquals("unknown_outcome", filteredJson.get("items").get(0).get("status").asText());
        assertEquals("timeout", filteredJson.get("items").get(0).get("failureClass").asText());
        assertEquals("apr_b", filteredJson.get("items").get(0).get("idempotencyKey").asText());

        HttpResponse<String> firstPage = send("GET", path + "?limit=1", approver, null);
        assertEquals(200, firstPage.statusCode(), firstPage.body());
        JsonNode firstPageJson = json.readTree(firstPage.body());
        assertEquals(1, firstPageJson.get("items").size());
        assertEquals("wxe_c", firstPageJson.get("items").get(0).get("executionId").asText());
        String cursor = firstPageJson.get("nextCursor").asText();
        assertNotNull(cursor);
        HttpResponse<String> secondPage = send(
            "GET", path + "?limit=1&cursor=" + cursor, approver, null);
        assertEquals(200, secondPage.statusCode(), secondPage.body());
        JsonNode secondPageJson = json.readTree(secondPage.body());
        assertEquals(1, secondPageJson.get("items").size());
        assertEquals("wxe_b", secondPageJson.get("items").get(0).get("executionId").asText());
        assertFalse(secondPage.body().contains("wxe_c"));
        assertEquals(400, send("GET", path + "?cursor=not-a-cursor", approver, null).statusCode());
        assertEquals(400, send("GET", path + "?status=bogus", approver, null).statusCode());
        assertEquals(400, send("GET", path + "?limit=201", approver, null).statusCode());

        HttpResponse<String> auditorList = send("GET", path, auditor, null);
        assertEquals(200, auditorList.statusCode(), auditorList.body());
        assertTrue(auditorList.body().contains("wxe_b"));
        assertEquals(404, send("GET", path + "/wxe_foreign", approver, null).statusCode());
        assertEquals(200, send("GET", path + "/wxe_foreign", otherScope, null).statusCode());
        assertEquals(404, send("GET", path + "/wxe_b", otherScope, null).statusCode());
        assertEquals(404, send("GET", path + "/missing", approver, null).statusCode());
    }

    @Test
    void auditorIsReadOnlyAndApproverResolutionIsAuditedAndNeverExecutesAgain() throws Exception {
        Scope scope = scope();
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String approver = tokens.issue(
            scope.tenant(), scope.workspace(), "carol", scope.agent(), 60,
            List.of("approver")).value();
        String auditor = tokens.issue(
            scope.tenant(), scope.workspace(), "dave", scope.agent(), 60,
            List.of("auditor")).value();
        String owner = tokens.issue(
            scope.tenant(), scope.workspace(), "alice", scope.agent(), 60).value();
        String selfApprover = tokens.issue(
            scope.tenant(), scope.workspace(), "alice", scope.agent(), 60,
            List.of("approver")).value();
        Instant now = Instant.now();
        WriteExecutionRecord unknown = execution(
            scope, "wxe_resolve", "apr_resolve", "create_refund", now);
        WriteExecutionRecord succeeded = execution(
            scope, "wxe_done", "apr_done", "create_note", now);
        store().finish(unknown.executionId(), WriteExecutionStatus.UNKNOWN_OUTCOME,
            null, ToolFailureKind.CONNECTION_ERROR, now.plusSeconds(1));
        store().finish(succeeded.executionId(), WriteExecutionStatus.SUCCEEDED,
            "sha256:done", null, now.plusSeconds(1));

        String resolve = "/v1/approvals/executions/wxe_resolve/resolve";
        String body = "{\"outcome\":\"succeeded\",\"note\":\"verified upstream order #9001\"}";
        assertEquals(401, send("POST", resolve, null, body).statusCode());
        assertEquals(403, send("POST", resolve, owner, body).statusCode());
        assertEquals(403, send("POST", resolve, auditor, body).statusCode());
        assertEquals(403, send("POST", resolve, selfApprover, body).statusCode(),
            "the original requester cannot resolve their own execution under four eyes");
        assertEquals(404, send(
            "POST", "/v1/approvals/executions/missing/resolve", approver, body).statusCode());
        assertEquals(400, send("POST", resolve, approver,
            "{\"outcome\":\"succeeded\",\"note\":\"  \"}").statusCode());
        assertEquals(400, send("POST", resolve, approver,
            "{\"outcome\":\"maybe\",\"note\":\"reviewed\"}").statusCode());
        assertEquals(400, send("POST", resolve, approver,
            "{\"outcome\":\"succeeded\",\"note\":\"" + "x".repeat(501) + "\"}").statusCode());
        assertEquals(409, send("POST",
            "/v1/approvals/executions/wxe_done/resolve", approver, body).statusCode());

        HttpResponse<String> resolved = send("POST", resolve, approver, body);
        assertEquals(200, resolved.statusCode(), resolved.body());
        JsonNode resolvedJson = json.readTree(resolved.body());
        assertEquals("resolved_succeeded", resolvedJson.get("status").asText());
        assertEquals("carol", resolvedJson.get("resolvedBy").asText());
        assertEquals("verified upstream order #9001",
            resolvedJson.get("resolutionNote").asText());
        assertNotNull(resolvedJson.get("resolvedAt").asText());
        assertEquals("apr_resolve", resolvedJson.get("idempotencyKey").asText());
        assertEquals(1, resolvedJson.get("attemptCount").asInt());
        assertFalse(resolved.body().contains("arguments"));

        HttpResponse<String> idempotent = send("POST", resolve, approver, body);
        assertEquals(200, idempotent.statusCode(), idempotent.body());
        assertEquals("resolved_succeeded",
            json.readTree(idempotent.body()).get("status").asText());
        assertEquals(409, send("POST", resolve, approver,
            "{\"outcome\":\"failed\",\"note\":\"opposite conclusion\"}").statusCode());
        WriteExecutionRecord after = store().findById(unknown.executionId()).orElseThrow();
        assertEquals(WriteExecutionStatus.RESOLVED_SUCCEEDED, after.status());
        assertEquals(1, after.attemptCount());

        HttpResponse<String> detail = send(
            "GET", "/v1/approvals/executions/wxe_resolve", approver, null);
        assertEquals(200, detail.statusCode(), detail.body());
        assertEquals("resolved_succeeded",
            json.readTree(detail.body()).get("status").asText());
        assertTrue(detail.body().contains("verified upstream order #9001"));
    }

    private WriteExecutionRecord execution(
        Scope scope,
        String executionId,
        String approvalId,
        String toolName,
        Instant now
    ) {
        WriteExecutionRecord pending = WriteExecutionRecord.pending(
            executionId, approvalId, "run_" + executionId, "call_" + executionId, toolName,
            scope.tenant(), scope.workspace(), scope.agent(), "alice", now);
        assertTrue(store().begin(pending, now));
        return pending.claimed(now);
    }

    private static WriteExecutionStore store() {
        return context.getBean(WriteExecutionStore.class);
    }

    private static Scope scope() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return new Scope(
            "tenant-exec-" + suffix,
            "workspace-exec-" + suffix,
            "agent-exec-" + suffix);
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String token,
        String body
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Accept", "application/json");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        if ("POST".equals(method)) {
            builder.POST(body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.GET();
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Scope(String tenant, String workspace, String agent) {
    }
}
