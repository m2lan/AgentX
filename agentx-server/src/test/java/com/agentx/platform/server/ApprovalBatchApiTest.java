package com.agentx.platform.server;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.session.SessionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApprovalBatchApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "batch", "approval", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "batch", "approval", "test", "admin", "key", "0123456789", "abcdef");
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
            "--spring.datasource.url=jdbc:h2:mem:approval_batch_api_test;MODE=PostgreSQL;"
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
    void batchDecidesPerItemAndReportsPartialFailures() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String aliceToken = tokens.issue(
            "tenant-batch", "workspace-1", "alice", "agent-1", 120).value();
        String bobToken = tokens.issue(
            "tenant-batch", "workspace-1", "bob", "agent-1", 120,
            List.of("approver")).value();
        String carolOtherToken = tokens.issue(
            "tenant-batch-other", "workspace-1", "carol", "agent-1", 120).value();
        Principal alice = tokens.verify(aliceToken);
        Principal carolOther = tokens.verify(carolOtherToken);

        ToolApprovalStore store = context.getBean(ToolApprovalStore.class);
        String run1 = runningRun(alice, "batch-run-1");
        String run2 = runningRun(alice, "batch-run-2");
        String otherRun = runningRun(carolOther, "batch-other-tenant");
        createPending(store, "apr_batch_1", run1);
        createPending(store, "apr_batch_2", run1);
        createPending(store, "apr_batch_3", run2);
        createPending(store, "apr_batch_4", run2);
        createPending(store, "apr_batch_other", otherRun);

        // The owner cannot bypass four-eyes through a batch request.
        HttpResponse<String> ownerResponse = sendBatch(aliceToken, batchBody(
            item(run1, "apr_batch_1", "approve"),
            item(run1, "apr_batch_2", "reject")));
        assertEquals(200, ownerResponse.statusCode(), ownerResponse.body());
        List<Map<String, Object>> ownerResults = results(ownerResponse.body());
        assertEquals(2, ownerResults.size());
        for (Map<String, Object> result : ownerResults) {
            assertFalse((Boolean) result.get("ok"), ownerResponse.body());
            assertNull(result.get("approval"));
            Map<String, Object> error = map(result.get("error"));
            assertEquals("forbidden", error.get("code"));
            assertTrue(((String) error.get("message")).contains("independent approver"));
        }
        assertPending(store, "apr_batch_1");
        assertPending(store, "apr_batch_2");

        HttpResponse<String> response = sendBatch(bobToken, batchBody(
            item(run1, "apr_batch_1", "approve"),
            item(run1, "apr_batch_2", "reject"),
            item(run1, "apr_batch_4", "approve"),
            item(run1, "apr_batch_unknown", "approve"),
            item(otherRun, "apr_batch_other", "approve"),
            item(run2, "apr_batch_3", "approve")));
        assertEquals(200, response.statusCode(), response.body());
        List<Map<String, Object>> results = results(response.body());
        assertEquals(6, results.size());
        assertEquals(List.of(0, 1, 2, 3, 4, 5),
            results.stream().map(result -> ((Number) result.get("index")).intValue()).toList());
        assertTrue((Boolean) results.get(0).get("ok"), response.body());
        assertEquals("approved", map(results.get(0).get("approval")).get("status"));
        assertEquals("bob", map(results.get(0).get("approval")).get("decidedBy"));
        assertTrue((Boolean) results.get(1).get("ok"), response.body());
        assertEquals("rejected", map(results.get(1).get("approval")).get("status"));
        assertEquals("bob", map(results.get(1).get("approval")).get("decidedBy"));
        for (int index : List.of(2, 3, 4)) {
            assertFalse((Boolean) results.get(index).get("ok"), response.body());
            assertNull(results.get(index).get("approval"));
            assertEquals("not_found", map(results.get(index).get("error")).get("code"));
        }
        assertTrue((Boolean) results.get(5).get("ok"), response.body());
        assertEquals("approved", map(results.get(5).get("approval")).get("status"));

        assertEquals(ToolApprovalStatus.APPROVED, status(store, "apr_batch_1"));
        assertEquals(ToolApprovalStatus.REJECTED, status(store, "apr_batch_2"));
        assertEquals(ToolApprovalStatus.APPROVED, status(store, "apr_batch_3"));
        assertPending(store, "apr_batch_other");
        assertPending(store, "apr_batch_4");

        // Repeated identical decisions are idempotent; opposite decisions are conflicts.
        HttpResponse<String> repeated = sendBatch(bobToken, batchBody(
            item(run1, "apr_batch_1", "approve"),
            item(run1, "apr_batch_2", "approve"),
            item(run2, "apr_batch_3", "reject")));
        assertEquals(200, repeated.statusCode(), repeated.body());
        List<Map<String, Object>> repeatedResults = results(repeated.body());
        assertTrue((Boolean) repeatedResults.get(0).get("ok"), repeated.body());
        assertFalse((Boolean) repeatedResults.get(1).get("ok"), repeated.body());
        assertEquals("conflict", map(repeatedResults.get(1).get("error")).get("code"));
        assertFalse((Boolean) repeatedResults.get(2).get("ok"), repeated.body());
        assertEquals("conflict", map(repeatedResults.get(2).get("error")).get("code"));
    }

    @Test
    void rejectsMalformedBatchRequestsWithoutDecidingAnything() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String aliceToken = tokens.issue(
            "tenant-batch-validation", "workspace-1", "alice", "agent-1", 120).value();
        String bobToken = tokens.issue(
            "tenant-batch-validation", "workspace-1", "bob", "agent-1", 120,
            List.of("approver")).value();
        Principal alice = tokens.verify(aliceToken);
        ToolApprovalStore store = context.getBean(ToolApprovalStore.class);
        String runId = runningRun(alice, "batch-validation-run");
        createPending(store, "apr_batch_v1", runId);

        assertInvalid(aliceToken, "", "Malformed request body");
        assertInvalid(aliceToken, "{}", "decisions must contain");
        assertInvalid(aliceToken, "{\"decisions\":[]}", "decisions must contain");
        assertInvalid(aliceToken, "{\"decisions\":[null]}", "must not be null");
        assertInvalid(aliceToken, batchBody(
                item(runId, "apr_batch_v1", "maybe")), "decision must be approve or reject");
        assertInvalid(aliceToken, batchBody(
                item("", "apr_batch_v1", "approve")), "runId must be between");
        assertInvalid(aliceToken, batchBody(
                item(runId, " ", "approve")), "approvalId must be between");
        assertInvalid(aliceToken, batchBody(
                item(runId, "apr_" + "x".repeat(200), "approve")),
            "approvalId must be between");
        assertInvalid(aliceToken, batchBody(
                item(runId, "apr_batch_v1", "approve"),
                item(runId, "apr_batch_v1", "reject")), "Duplicate approvalId");
        List<String> tooMany = new ArrayList<>();
        for (int index = 0; index < 51; index++) {
            tooMany.add(item(runId, "apr_many_" + index, "approve"));
        }
        assertInvalid(aliceToken, batchBody(tooMany.toArray(String[]::new)),
            "between 1 and 50");
        assertInvalid(aliceToken, "{", "Malformed request body");
        assertPending(store, "apr_batch_v1");

        // Authentication is still required; the valid approver token leaves the item pending
        // only because this request is malformed and never reaches a transition.
        HttpResponse<String> unauthenticated = sendRaw("POST", "/v1/approvals/batch-decide",
            null, batchBody(item(runId, "apr_batch_v1", "approve")));
        assertEquals(401, unauthenticated.statusCode(), unauthenticated.body());
        assertPending(store, "apr_batch_v1");

        HttpResponse<String> valid = sendBatch(bobToken, batchBody(
            item(runId, "apr_batch_v1", "approve")));
        assertEquals(200, valid.statusCode(), valid.body());
        assertTrue((Boolean) results(valid.body()).get(0).get("ok"));
        assertEquals(ToolApprovalStatus.APPROVED, status(store, "apr_batch_v1"));
    }

    private String runningRun(Principal owner, String label) {
        String sessionId = context.getBean(SessionService.class)
            .create(owner, label, null).sessionId();
        RunService runs = context.getBean(RunService.class);
        AgentRun run = runs.start(owner, sessionId, "write", label).run();
        runs.claimForExecution(run.runId(), "batch-worker", Instant.now().plusSeconds(60));
        return run.runId();
    }

    private static void createPending(ToolApprovalStore store, String approvalId, String runId) {
        Instant now = Instant.now();
        store.createPending(new ToolApproval(
            approvalId,
            runId,
            "call_" + approvalId,
            "create_refund",
            Map.of("orderId", "o-" + approvalId, "amount", 42),
            ToolApprovalStatus.PENDING,
            now,
            null,
            null,
            null,
            null), now);
    }

    private static void assertPending(ToolApprovalStore store, String approvalId) {
        assertEquals(ToolApprovalStatus.PENDING, status(store, approvalId));
    }

    private static ToolApprovalStatus status(ToolApprovalStore store, String approvalId) {
        return store.findById(approvalId).orElseThrow().status();
    }

    private void assertInvalid(String token, String body, String messagePart) throws Exception {
        HttpResponse<String> response = sendBatch(token, body);
        assertEquals(400, response.statusCode(), response.body());
        Map<String, Object> error = json.readValue(
            response.body(), new TypeReference<Map<String, Object>>() {
            });
        assertEquals("invalid_request", error.get("code"), response.body());
        assertTrue(((String) error.get("message")).contains(messagePart), response.body());
    }

    private HttpResponse<String> sendBatch(String token, String body) throws Exception {
        return sendRaw("POST", "/v1/approvals/batch-decide", token, body);
    }

    private HttpResponse<String> sendRaw(
        String method,
        String path,
        String token,
        String body
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if ("POST".equals(method)) {
            builder.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
        } else {
            builder.GET();
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private List<Map<String, Object>> results(String body) throws Exception {
        Map<String, Object> response = json.readValue(
            body, new TypeReference<Map<String, Object>>() {
            });
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> results =
            (List<Map<String, Object>>) response.get("results");
        return results;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    private static String batchBody(String... items) {
        return "{\"decisions\":[" + String.join(",", items) + "]}";
    }

    private static String item(String runId, String approvalId, String decision) {
        return "{\"runId\":\"" + runId + "\",\"approvalId\":\"" + approvalId
            + "\",\"decision\":\"" + decision + "\"}";
    }
}
