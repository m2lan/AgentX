package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEventTypes;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolCallAuditApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "audit", "api", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "audit", "api", "test", "admin", "key", "0123456789", "abcdef");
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
            "--spring.datasource.url=jdbc:h2:mem:tool_audit_api_test;MODE=PostgreSQL;"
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
    void auditorRoleReadsScopedToolMetadataWithLimitAndWithoutContent() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String aliceToken = tokens.issue(
            "tenant-audit", "workspace-1", "alice", "agent-1", 120).value();
        Principal alice = tokens.verify(aliceToken);
        String auditorToken = tokens.issue(
            "tenant-audit", "workspace-1", "auditor-1", "agent-1", 120,
            List.of("auditor")).value();
        String otherTenantAuditor = tokens.issue(
            "tenant-other", "workspace-1", "auditor-2", "agent-1", 120,
            List.of("auditor")).value();

        SessionService sessions = context.getBean(SessionService.class);
        RunService runService = context.getBean(RunService.class);
        RunStore runStore = context.getBean(RunStore.class);
        String sessionId = sessions.create(alice, "audit API", null).sessionId();
        AgentRun queued = runService.start(alice, sessionId, "lookup", "audit-api").run();
        runService.claimForExecution(
            queued.runId(), "audit-worker", Instant.now().plusSeconds(60));
        runStore.appendToolEvent(queued.runId(), "audit-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_1", "lookup_customer", null, Instant.now());
        runStore.appendToolEvent(queued.runId(), "audit-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_1", "lookup_customer", null, Instant.now());

        HttpResponse<String> response = send("/v1/audit/tool-calls", auditorToken);
        assertEquals(200, response.statusCode(), response.body());
        assertTrue(response.body().contains(queued.runId()), response.body());
        assertTrue(response.body().contains("\"toolName\":\"lookup_customer\""), response.body());
        assertTrue(response.body().contains("\"toolCallId\":\"call_1\""), response.body());
        assertTrue(response.body().contains("\"externalUserId\":\"alice\""), response.body());
        assertTrue(response.body().contains("\"eventType\":\"tool.call.started\""), response.body());
        assertFalse(response.body().contains("arguments"), response.body());

        HttpResponse<String> limited = send("/v1/audit/tool-calls?limit=1", auditorToken);
        assertEquals(200, limited.statusCode(), limited.body());
        assertEquals(1, limited.body().split("\"runId\"").length - 1, limited.body());
        assertEquals(403, send("/v1/audit/tool-calls", aliceToken).statusCode());
        assertEquals(400, send("/v1/audit/tool-calls?limit=0", auditorToken).statusCode());
        assertEquals(400, send("/v1/audit/tool-calls?limit=501", auditorToken).statusCode());
        HttpResponse<String> otherScope = send("/v1/audit/tool-calls", otherTenantAuditor);
        assertEquals(200, otherScope.statusCode(), otherScope.body());
        assertFalse(otherScope.body().contains(queued.runId()), otherScope.body());
    }

    private HttpResponse<String> send(String path, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token)
            .GET()
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
