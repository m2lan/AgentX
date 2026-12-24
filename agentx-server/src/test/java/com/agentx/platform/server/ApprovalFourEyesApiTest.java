package com.agentx.platform.server;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.server.web.ApprovalController;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApprovalFourEyesApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "four", "eyes", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "four", "eyes", "test", "admin", "key", "0123456789", "abcdef");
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
            "--spring.datasource.url=jdbc:h2:mem:four_eyes_api_test;MODE=PostgreSQL;"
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
    void ownerCanViewButIndependentScopedApproverMustDecide() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String aliceToken = tokens.issue(
            "tenant-four", "workspace-1", "alice", "agent-1", 120).value();
        Principal alice = tokens.verify(aliceToken);
        String sessionId = context.getBean(SessionService.class)
            .create(alice, "four-eyes API", null).sessionId();
        RunService runs = context.getBean(RunService.class);
        AgentRun queued = runs.start(alice, sessionId, "refund", "four-eyes-api").run();
        runs.claimForExecution(queued.runId(), "four-eyes-worker", Instant.now().plusSeconds(60));
        ToolApprovalStore approvals = context.getBean(ToolApprovalStore.class);
        ToolApproval pending = new ToolApproval(
            "apr_four_1", queued.runId(), "call_1", "create_refund",
            Map.of("orderId", "o-1", "amount", 42),
            ToolApprovalStatus.PENDING, Instant.now(), null, null, null, null);
        approvals.createPending(pending, Instant.now());

        String runPath = "/v1/runs/" + queued.runId() + "/approvals";
        HttpResponse<String> ownerList = send("GET", runPath, aliceToken);
        assertEquals(200, ownerList.statusCode(), ownerList.body());
        assertTrue(ownerList.body().contains("\"amount\":42"));

        HttpResponse<String> selfApprove = send("POST", runPath + "/apr_four_1/approve", aliceToken);
        assertEquals(403, selfApprove.statusCode(), selfApprove.body());
        assertTrue(selfApprove.body().contains("\"code\":\"forbidden\""), selfApprove.body());
        assertTrue(send("GET", runPath, aliceToken).body().contains("\"status\":\"pending\""));
        assertEquals(404,
            send("POST", runPath + "/apr_unknown/approve", aliceToken).statusCode());

        // A separate user gets the approver role from the host-admin token endpoint.
        HttpResponse<String> tokenResponse = postJson(
            "/v1/embed-tokens",
            "{\"tenantId\":\"tenant-four\",\"workspaceId\":\"workspace-1\","
                + "\"externalUserId\":\"bob\",\"agentId\":\"agent-1\",\"ttlSeconds\":120,"
                + "\"roles\":[\"approver\"]}");
        assertEquals(200, tokenResponse.statusCode(), tokenResponse.body());
        JsonNode tokenNode = json.readTree(tokenResponse.body());
        String bobToken = tokenNode.get("token").asString();
        Principal bob = tokens.verify(bobToken);
        assertEquals("bob", bob.externalUserId());
        assertEquals(Set.of("approver"), bob.roles());

        // Bob also owns a run so the queue can prove own requests are excluded.
        String bobSessionId = context.getBean(SessionService.class)
            .create(bob, "bob own", null).sessionId();
        AgentRun bobQueued = runs.start(bob, bobSessionId, "own refund", "bob-own").run();
        runs.claimForExecution(bobQueued.runId(), "bob-worker", Instant.now().plusSeconds(60));
        ToolApproval bobPending = new ToolApproval(
            "apr_bob_own", bobQueued.runId(), "call_bob", "create_refund",
            Map.of("orderId", "o-2", "amount", 7),
            ToolApprovalStatus.PENDING, Instant.now(), null, null, null, null);
        approvals.createPending(bobPending, Instant.now());

        // The owner cannot self-approve merely by holding the approver role.
        String aliceApproverToken = tokens.issue(
            "tenant-four", "workspace-1", "alice", "agent-1", 120, List.of("approver")).value();
        assertEquals(403,
            send("POST", runPath + "/apr_four_1/approve", aliceApproverToken).statusCode());

        // Same-scope users without the role, and approvers in a different scope, see 404.
        String carolToken = tokens.issue(
            "tenant-four", "workspace-1", "carol", "agent-1", 120).value();
        assertEquals(404, send("GET", runPath, carolToken).statusCode());
        assertEquals(404, send("POST", runPath + "/apr_four_1/approve", carolToken).statusCode());
        String otherAgentApprover = tokens.issue(
            "tenant-four", "workspace-1", "dave", "agent-2", 120, List.of("approver")).value();
        assertEquals(404, send("GET", runPath, otherAgentApprover).statusCode());
        String otherTenantApprover = tokens.issue(
            "tenant-other", "workspace-1", "erin", "agent-1", 120, List.of("approver")).value();
        assertEquals(404, send("POST", runPath + "/apr_four_1/approve", otherTenantApprover).statusCode());

        // Cross-run queue: approver role required, scoped, own runs excluded.
        assertEquals(403, send("GET", "/v1/approvals/pending", aliceToken).statusCode());
        assertEquals(403, send("GET", "/v1/approvals/pending", carolToken).statusCode());
        HttpResponse<String> queue = send("GET", "/v1/approvals/pending", bobToken);
        assertEquals(200, queue.statusCode(), queue.body());
        assertTrue(queue.body().contains("\"approvalId\":\"apr_four_1\""), queue.body());
        assertFalse(queue.body().contains("apr_bob_own"), queue.body());
        assertTrue(queue.body().contains("\"amount\":42"), queue.body());
        HttpResponse<String> otherAgentQueue =
            send("GET", "/v1/approvals/pending", otherAgentApprover);
        assertEquals(200, otherAgentQueue.statusCode(), otherAgentQueue.body());
        assertFalse(otherAgentQueue.body().contains("apr_four_1"), otherAgentQueue.body());
        HttpResponse<String> otherTenantQueue =
            send("GET", "/v1/approvals/pending", otherTenantApprover);
        assertEquals(200, otherTenantQueue.statusCode(), otherTenantQueue.body());
        assertFalse(otherTenantQueue.body().contains("apr_four_1"), otherTenantQueue.body());
        assertEquals(400,
            send("GET", "/v1/approvals/pending?limit=0", bobToken).statusCode());
        assertEquals(400,
            send("GET", "/v1/approvals/pending?limit=201", bobToken).statusCode());

        HttpResponse<String> approverList = send("GET", runPath, bobToken);
        assertEquals(200, approverList.statusCode(), approverList.body());
        assertTrue(approverList.body().contains("\"amount\":42"));

        HttpResponse<String> approved = send("POST", runPath + "/apr_four_1/approve", bobToken);
        assertEquals(200, approved.statusCode(), approved.body());
        assertTrue(approved.body().contains("\"status\":\"approved\""), approved.body());
        assertTrue(approved.body().contains("\"decidedBy\":\"bob\""), approved.body());
        HttpResponse<String> queueAfterApproval =
            send("GET", "/v1/approvals/pending", bobToken);
        assertEquals(200, queueAfterApproval.statusCode(), queueAfterApproval.body());
        assertFalse(queueAfterApproval.body().contains("apr_four_1"), queueAfterApproval.body());
        assertEquals(403, send("POST",
            "/v1/runs/" + bobQueued.runId() + "/approvals/apr_bob_own/approve",
            bobToken).statusCode());
        assertEquals(200, send("POST", runPath + "/apr_four_1/approve", bobToken).statusCode());
        assertEquals(409, send("POST", runPath + "/apr_four_1/reject", bobToken).statusCode());
    }

    @Test
    void pendingQueueSupportsScopedFiltersAndKeysetCursorPagination() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String tenant = "tenant-queue-page";
        String aliceToken = tokens.issue(tenant, "workspace-1", "alice", "agent-1", 120).value();
        String carolToken = tokens.issue(tenant, "workspace-1", "carol", "agent-1", 120).value();
        String bobApproverToken = tokens.issue(
            tenant, "workspace-1", "bob", "agent-1", 120, List.of("approver")).value();
        String otherTenantApproverToken = tokens.issue(
            "tenant-queue-other", "workspace-1", "bob", "agent-1", 120,
            List.of("approver")).value();
        Principal alice = tokens.verify(aliceToken);
        Principal carol = tokens.verify(carolToken);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runs = context.getBean(RunService.class);
        ToolApprovalStore approvals = context.getBean(ToolApprovalStore.class);
        AgentRun aliceRun = runs.start(alice,
            sessions.create(alice, "queue page alice", null).sessionId(), "a", "queue-page-a").run();
        runs.claimForExecution(aliceRun.runId(), "queue-page-worker",
            Instant.now().plusSeconds(60));
        AgentRun carolRun = runs.start(carol,
            sessions.create(carol, "queue page carol", null).sessionId(), "c", "queue-page-c").run();
        runs.claimForExecution(carolRun.runId(), "queue-page-worker",
            Instant.now().plusSeconds(60));
        Instant base = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        createPending(approvals, "apr_qp_a1", aliceRun.runId(), "call_a1", "create_refund", base);
        createPending(approvals, "apr_qp_a2", aliceRun.runId(), "call_a2", "create_note", base);
        createPending(approvals, "apr_qp_c1", carolRun.runId(), "call_c1", "create_refund", base);
        createPending(approvals, "apr_qp_c2", carolRun.runId(), "call_c2", "create_refund",
            base.plusMillis(1));

        HttpResponse<String> first =
            send("GET", "/v1/approvals/pending?limit=2", bobApproverToken);
        assertEquals(List.of("apr_qp_a1", "apr_qp_a2"), approvalIds(first));
        assertTrue(first.body().contains("\"arguments\""), first.body());
        String cursor = first.headers()
            .firstValue(ApprovalController.NEXT_CURSOR_HEADER).orElseThrow();
        HttpResponse<String> second = send(
            "GET", "/v1/approvals/pending?limit=2&cursor=" + cursor, bobApproverToken);
        assertEquals(List.of("apr_qp_c1", "apr_qp_c2"), approvalIds(second));
        assertTrue(second.headers()
            .firstValue(ApprovalController.NEXT_CURSOR_HEADER).isEmpty());

        assertEquals(List.of("apr_qp_a1", "apr_qp_c1", "apr_qp_c2"), approvalIds(
            send("GET", "/v1/approvals/pending?toolName=create_refund", bobApproverToken)));
        assertEquals(List.of("apr_qp_c1", "apr_qp_c2"), approvalIds(
            send("GET", "/v1/approvals/pending?externalUserId=carol", bobApproverToken)));
        assertEquals(List.of("apr_qp_c1", "apr_qp_c2"), approvalIds(send(
            "GET", "/v1/approvals/pending?toolName=create_refund&externalUserId=carol",
            bobApproverToken)));
        assertEquals(List.of(), approvalIds(
            send("GET", "/v1/approvals/pending?toolName=missing_tool", bobApproverToken)));
        assertEquals(List.of(), approvalIds(
            send("GET", "/v1/approvals/pending", otherTenantApproverToken)));
        assertEquals(403,
            send("GET", "/v1/approvals/pending", aliceToken).statusCode());

        for (String invalidQuery : List.of(
            "cursor=not-a-cursor",
            "toolName=",
            "toolName=" + "t".repeat(129),
            "externalUserId=" + "u".repeat(129),
            "limit=0",
            "limit=201"
        )) {
            assertEquals(400,
                send("GET", "/v1/approvals/pending?" + invalidQuery, bobApproverToken).statusCode(),
                invalidQuery);
        }
    }

    private static void createPending(
        ToolApprovalStore approvals,
        String approvalId,
        String runId,
        String callId,
        String toolName,
        Instant createdAt
    ) {
        approvals.createPending(new ToolApproval(
            approvalId, runId, callId, toolName, Map.of("orderId", "o-1", "amount", 42),
            ToolApprovalStatus.PENDING, createdAt, null, null, null, null), createdAt);
    }

    private List<String> approvalIds(HttpResponse<String> response) throws Exception {
        assertEquals(200, response.statusCode(), response.body());
        List<String> ids = new ArrayList<>();
        for (JsonNode item : json.readTree(response.body())) {
            ids.add(item.get("approvalId").asString());
        }
        return ids;
    }

    private HttpResponse<String> send(String method, String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token)
            .header("Accept", "application/json");
        if ("POST".equals(method)) {
            builder.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            builder.GET();
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("X-AgentX-Admin-Key", ADMIN_KEY)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
