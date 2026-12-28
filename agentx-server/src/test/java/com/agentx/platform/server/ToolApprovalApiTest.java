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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolApprovalApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "approval", "events", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "approval", "events", "test", "admin", "key", "0123456789", "abcdef");

    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=false",
            "--spring.datasource.url=jdbc:h2:mem:approval_api_test;MODE=PostgreSQL;"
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
    void ownerCanInspectApproveAndRejectButAnotherUserGets404() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String aliceToken = tokens.issue(
            "tenant-approval", "workspace-1", "alice", "agent-1", 60).value();
        String bobToken = tokens.issue(
            "tenant-approval", "workspace-1", "bob", "agent-1", 60).value();
        Principal alice = tokens.verify(aliceToken);
        String sessionId = context.getBean(SessionService.class)
            .create(alice, "approval API", null).sessionId();
        RunService runs = context.getBean(RunService.class);
        AgentRun queued = runs.start(alice, sessionId, "refund", "approval-api").run();
        runs.claimForExecution(
            queued.runId(), "approval-api-worker", Instant.now().plusSeconds(60));
        ToolApprovalStore approvals = context.getBean(ToolApprovalStore.class);
        ToolApproval pending = new ToolApproval(
            "apr_api_1", queued.runId(), "call_1", "create_refund",
            Map.of("orderId", "o-1", "amount", 42),
            ToolApprovalStatus.PENDING, Instant.now(), null, null, null, null);
        approvals.createPending(pending, Instant.now());

        String runPath = "/v1/runs/" + queued.runId() + "/approvals";
        HttpResponse<String> list = send("GET", runPath, aliceToken);
        assertEquals(200, list.statusCode(), list.body());
        assertTrue(list.body().contains("\"status\":\"pending\""), list.body());
        assertTrue(list.body().contains("\"toolName\":\"create_refund\""), list.body());
        assertTrue(list.body().contains("\"amount\":42"), list.body());
        HttpResponse<String> detail = send("GET", runPath + "/apr_api_1", aliceToken);
        assertEquals(200, detail.statusCode(), detail.body());
        assertTrue(detail.body().contains("\"approvalId\":\"apr_api_1\""), detail.body());
        assertTrue(detail.body().contains("\"status\":\"pending\""), detail.body());
        assertTrue(detail.body().contains("\"amount\":42"), detail.body());
        String reviewerToken = tokens.issue(
            "tenant-approval", "workspace-1", "carol", "agent-1", 60,
            List.of("approver")).value();
        HttpResponse<String> reviewerDetail = send(
            "GET", runPath + "/apr_api_1", reviewerToken);
        assertEquals(200, reviewerDetail.statusCode(), reviewerDetail.body());
        assertTrue(reviewerDetail.body().contains("\"approvalId\":\"apr_api_1\""),
            reviewerDetail.body());
        assertTrue(reviewerDetail.body().contains("\"amount\":42"), reviewerDetail.body());
        assertEquals(404, send("GET", runPath + "/apr_api_1", bobToken).statusCode());
        assertEquals(404, send("GET", runPath + "/apr_unknown", aliceToken).statusCode());

        assertEquals(404, send("GET", runPath, bobToken).statusCode());
        assertEquals(404, send("POST", runPath + "/apr_api_1/approve", bobToken).statusCode());
        HttpResponse<String> stillPending = send("GET", runPath, aliceToken);
        assertEquals(200, stillPending.statusCode());
        assertTrue(stillPending.body().contains("\"status\":\"pending\""));

        HttpResponse<String> approved = send("POST", runPath + "/apr_api_1/approve", aliceToken);
        assertEquals(200, approved.statusCode(), approved.body());
        assertTrue(approved.body().contains("\"status\":\"approved\""), approved.body());
        assertTrue(approved.body().contains("\"decidedBy\":\"alice\""), approved.body());
        assertEquals(200, send("POST", runPath + "/apr_api_1/approve", aliceToken).statusCode());
        assertEquals(409, send("POST", runPath + "/apr_api_1/reject", aliceToken).statusCode());
        assertEquals(404, send("POST", runPath + "/apr_unknown/approve", aliceToken).statusCode());

        ToolApproval second = new ToolApproval(
            "apr_api_2", queued.runId(), "call_2", "create_refund",
            Map.of("orderId", "o-2", "amount", 7),
            ToolApprovalStatus.PENDING, Instant.now(), null, null, null, null);
        approvals.createPending(second, Instant.now());

        HttpResponse<String> limitedApprovals = send(
            "GET", runPath + "?limit=1", aliceToken);
        assertEquals(200, limitedApprovals.statusCode(), limitedApprovals.body());
        assertTrue(limitedApprovals.body().contains("\"approvalId\":\"apr_api_1\""));
        assertTrue(!limitedApprovals.body().contains("\"approvalId\":\"apr_api_2\""));
        String approvalCursor = limitedApprovals.headers()
            .firstValue("X-AgentX-Approval-Next-Cursor").orElse(null);
        assertTrue(approvalCursor != null);
        HttpResponse<String> secondApprovalPage = send(
            "GET", runPath + "?limit=1&cursor=" + approvalCursor, aliceToken);
        assertEquals(200, secondApprovalPage.statusCode(), secondApprovalPage.body());
        assertTrue(secondApprovalPage.body().contains("\"approvalId\":\"apr_api_2\""));
        assertTrue(!secondApprovalPage.body().contains("\"approvalId\":\"apr_api_1\""));
        assertTrue(secondApprovalPage.headers()
            .firstValue("X-AgentX-Approval-Next-Cursor").isEmpty());
        assertEquals(400, send(
            "GET", runPath + "?limit=1&cursor=not-a-cursor", aliceToken).statusCode());
        assertEquals(400, send("GET", runPath + "?limit=0", aliceToken).statusCode());
        assertEquals(400, send("GET", runPath + "?limit=201", aliceToken).statusCode());

        ToolApproval votePageApproval = new ToolApproval(
            "apr_votes_page", queued.runId(), "call_vote", "create_refund",
            Map.of("orderId", "o-vote", "amount", 3),
            ToolApprovalStatus.PENDING, Instant.now(), null, null, null, null);
        approvals.createPending(votePageApproval, Instant.now());
        approvals.approveWithQuorum(
            "apr_votes_page", "voter-a", 2, Instant.now().plusSeconds(1));
        approvals.approveWithQuorum(
            "apr_votes_page", "voter-b", 2, Instant.now().plusSeconds(2));
        String votePath = runPath + "/apr_votes_page/votes";
        HttpResponse<String> firstVotePage = send(
            "GET", votePath + "?limit=1", aliceToken);
        assertEquals(200, firstVotePage.statusCode(), firstVotePage.body());
        assertTrue(firstVotePage.body().contains("\"approverExternalUserId\":\"voter-a\""));
        assertTrue(!firstVotePage.body().contains("\"approverExternalUserId\":\"voter-b\""));
        String voteCursor = firstVotePage.headers()
            .firstValue("X-AgentX-Approval-Vote-Next-Cursor").orElse(null);
        assertTrue(voteCursor != null);
        HttpResponse<String> secondVotePage = send(
            "GET", votePath + "?limit=1&cursor=" + voteCursor, aliceToken);
        assertEquals(200, secondVotePage.statusCode(), secondVotePage.body());
        assertTrue(secondVotePage.body().contains("\"approverExternalUserId\":\"voter-b\""));
        assertTrue(!secondVotePage.body().contains("\"approverExternalUserId\":\"voter-a\""));
        assertTrue(secondVotePage.headers()
            .firstValue("X-AgentX-Approval-Vote-Next-Cursor").isEmpty());
        assertEquals(400, send(
            "GET", votePath + "?limit=1&cursor=not-a-cursor", aliceToken).statusCode());
        approvals.complete("apr_votes_page", true, Instant.now());

        assertEquals(200, send("POST", "/v1/runs/" + queued.runId() + "/cancel", aliceToken).statusCode());
        HttpResponse<String> cancelledDetail = send(
            "GET", runPath + "/apr_api_2", aliceToken);
        assertEquals(200, cancelledDetail.statusCode(), cancelledDetail.body());
        assertTrue(cancelledDetail.body().contains("\"status\":\"cancelled\""),
            cancelledDetail.body());
        assertFalse(cancelledDetail.body().contains("\"status\":\"pending\""),
            cancelledDetail.body());
        HttpResponse<String> afterCancel = send("GET", runPath, aliceToken);
        assertEquals(200, afterCancel.statusCode(), afterCancel.body());
        assertTrue(afterCancel.body().contains("\"approvalId\":\"apr_api_1\""), afterCancel.body());
        assertTrue(afterCancel.body().contains("\"approvalId\":\"apr_api_2\""), afterCancel.body());
        assertTrue(afterCancel.body().contains("\"status\":\"cancelled\""), afterCancel.body());
        assertEquals(409, send("POST", runPath + "/apr_api_2/approve", aliceToken).statusCode());
        assertFalse(afterCancel.body().contains("\"status\":\"pending\""), afterCancel.body());

        // Public run events carry approval.requested / approval.decided without arguments.
        HttpResponse<String> events = send("GET", "/v1/runs/" + queued.runId() + "/events", aliceToken);
        assertEquals(200, events.statusCode(), events.body());
        assertTrue(events.body().contains("\"type\":\"approval.requested\""), events.body());
        assertTrue(events.body().contains("\"type\":\"approval.decided\""), events.body());
        assertTrue(events.body().contains("\"status\":\"approved\""), events.body());
        assertTrue(events.body().contains("\"status\":\"cancelled\""), events.body());
        assertFalse(events.body().contains("o-1"), "approval arguments must never enter public events");
        assertFalse(events.body().contains("o-2"), "approval arguments must never enter public events");
        assertEquals(404, send("GET", "/v1/runs/" + queued.runId() + "/events", bobToken).statusCode());

        // Retention redacts terminal arguments while keeping the approval rows.
        approvals.complete("apr_api_1", true, Instant.now());
        assertEquals(3, context.getBean(
            com.agentx.platform.core.approval.ToolApprovalService.class)
            .redactTerminalArgumentsBefore(Instant.now().plusSeconds(1)));
        HttpResponse<String> redacted = send("GET", runPath, aliceToken);
        assertEquals(200, redacted.statusCode());
        assertFalse(redacted.body().contains("amount"), redacted.body());
        assertTrue(redacted.body().contains("\"arguments\":{}"), redacted.body());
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
}
