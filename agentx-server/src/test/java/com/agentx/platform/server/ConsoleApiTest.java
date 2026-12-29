package com.agentx.platform.server;

import com.agentx.platform.core.agent.AgentService;
import com.agentx.platform.core.agent.ReadOnlyToolCatalog;
import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.execution.WriteExecutionStore;
import com.agentx.platform.core.tool.ToolFailureKind;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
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

class ConsoleApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "console", "api", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "console", "api", "test", "admin", "key", "0123456789", "abcdef");
    private static final String ADMIN_USERNAME = "pilot-admin";
    private static final String ADMIN_PASSWORD = "console-admin-password-2026";
    private static final String APPROVER_USERNAME = "pilot-approver";
    private static final String APPROVER_PASSWORD = "console-approver-password-2026";
    private static final String TENANT = "tenant-console";
    private static final String WORKSPACE = "workspace-console";

    private static ConfigurableApplicationContext context;
    private static int port;
    private static String baseUrl;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Configuration
    static class CatalogConfig {
        @Bean
        @Primary
        ReadOnlyToolCatalog consoleTestCatalog() {
            return (tenant, workspace, agent) -> {
                if (!TENANT.equals(tenant) || !WORKSPACE.equals(workspace)) {
                    return List.of();
                }
                return List.of(
                    new ReadOnlyToolCatalog.Entry("orders_read", "http", true),
                    new ReadOnlyToolCatalog.Entry("mcp_echo", "mcp", true),
                    new ReadOnlyToolCatalog.Entry("refund_write", "http", false)
                );
            };
        }
    }

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(
            AgentxPlatformApplication.class, CatalogConfig.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=false",
            "--agentx.agents.model-refs=default,fast",
            "--agentx.agents.models.default.display-name=Default Model",
            "--agentx.agents.models.default.description=General purpose model",
            "--agentx.agents.models.fast.display-name=Fast Model",
            "--agentx.agents.models.fast.description=Low latency model",
            "--agentx.console.enabled=true",
            "--agentx.console.admin.username=" + ADMIN_USERNAME,
            "--agentx.console.admin.password=" + ADMIN_PASSWORD,
            "--agentx.console.admin.tenant-id=" + TENANT,
            "--agentx.console.admin.workspace-id=" + WORKSPACE,
            "--agentx.console.approvers[0].username=" + APPROVER_USERNAME,
            "--agentx.console.approvers[0].password=" + APPROVER_PASSWORD,
            "--agentx.console.approvers[0].tenant-id=" + TENANT,
            "--agentx.console.approvers[0].workspace-id=" + WORKSPACE,
            "--agentx.console.approvers[0].agent-id=agent-a",
            "--agentx.console.approvers[0].external-user-id=approver-1",
            "--spring.datasource.url=jdbc:h2:mem:console_api_test;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        );
        port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
        baseUrl = "http://127.0.0.1:" + port;
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void consoleRequiresSessionAndSeparatesApproverIdentity() throws Exception {
        HttpResponse<String> anonymous = send("GET", "/console/api/agents", null, null, null);
        assertEquals(401, anonymous.statusCode());
        assertEquals("no-store", anonymous.headers().firstValue("Cache-Control").orElse(""));
        assertEquals("nosniff", anonymous.headers()
            .firstValue("X-Content-Type-Options").orElse(""));

        HttpResponse<String> wrong = send("POST", "/console/api/auth/login", null, null,
            "{\"username\":\"" + ADMIN_USERNAME + "\",\"password\":\"wrong-password-123\"}");
        assertEquals(401, wrong.statusCode());
        assertTrue(wrong.headers().firstValue("Set-Cookie").isEmpty());

        HttpResponse<String> login = send("POST", "/console/api/auth/login", null, null,
            "{\"username\":\"" + ADMIN_USERNAME + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}");
        assertEquals(200, login.statusCode(), login.body());
        String setCookie = login.headers().firstValue("Set-Cookie").orElseThrow();
        String adminCookie = setCookie.split(";", 2)[0];
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("SameSite=Strict"));
        assertTrue(setCookie.contains("Path=/console"));
        assertFalse(login.body().contains(ADMIN_KEY));
        JsonNode sessionJson = json.readTree(login.body());
        String csrf = sessionJson.get("csrfToken").asText();
        assertTrue(sessionJson.get("approvalEntryAvailable").asBoolean());

        HttpResponse<String> noCsrf = send("POST", "/console/api/agents", adminCookie, null,
            "{\"agentId\":\"agent-a\",\"name\":\"Support\",\"description\":\"d\","
                + "\"systemPrompt\":\"You are support\",\"modelRef\":\"default\","
                + "\"tools\":[\"orders_read\"]}");
        assertEquals(403, noCsrf.statusCode());

        HttpResponse<String> crossSite = sendWithOrigin("POST", "/console/api/agents", adminCookie, csrf,
            "{\"agentId\":\"agent-a\",\"name\":\"Support\",\"description\":\"d\","
                + "\"systemPrompt\":\"You are support\",\"modelRef\":\"default\","
                + "\"tools\":[\"orders_read\"]}",
            "http://evil.example");
        assertEquals(403, crossSite.statusCode());

        HttpResponse<String> created = send("POST", "/console/api/agents", adminCookie, csrf,
            "{\"agentId\":\"agent-a\",\"name\":\"Support\",\"description\":\"d\","
                + "\"systemPrompt\":\"You are support\",\"modelRef\":\"default\","
                + "\"tools\":[\"orders_read\"]}");
        assertEquals(201, created.statusCode(), created.body());
        JsonNode createdJson = json.readTree(created.body());
        assertEquals(1, createdJson.get("draft").get("revision").asLong());
        assertTrue(createdJson.get("published").isNull());

        HttpResponse<String> duplicate = send("POST", "/console/api/agents", adminCookie, csrf,
            "{\"agentId\":\"agent-a\",\"name\":\"Other\",\"description\":\"\","
                + "\"systemPrompt\":\"Other\",\"modelRef\":\"default\",\"tools\":[]}");
        assertEquals(409, duplicate.statusCode());

        HttpResponse<String> list = send("GET", "/console/api/agents", adminCookie, null, null);
        assertEquals(200, list.statusCode(), list.body());
        assertTrue(list.body().contains("\"agentId\":\"agent-a\""));

        HttpResponse<String> stale = send("PUT", "/console/api/agents/agent-a/draft",
            adminCookie, csrf,
            "{\"revision\":99,\"name\":\"Stale\",\"description\":\"\","
                + "\"systemPrompt\":\"Stale\",\"modelRef\":\"default\",\"tools\":[]}");
        assertEquals(409, stale.statusCode());
        assertTrue(stale.body().contains("Agent draft has been modified"));

        HttpResponse<String> saved = send("PUT", "/console/api/agents/agent-a/draft",
            adminCookie, csrf,
            "{\"revision\":1,\"name\":\"Support 2\",\"description\":\"d2\","
                + "\"systemPrompt\":\"You are support v2\",\"modelRef\":\"default\","
                + "\"tools\":[\"orders_read\",\"mcp_echo\"]}");
        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals(2, json.readTree(saved.body()).get("draft").get("revision").asLong());

        HttpResponse<String> published = send("POST", "/console/api/agents/agent-a/publish",
            adminCookie, csrf, "{\"revision\":2}");
        assertEquals(200, published.statusCode(), published.body());
        JsonNode version1 = json.readTree(published.body());
        assertEquals(1, version1.get("version").asLong());
        assertEquals(2, version1.get("sourceRevision").asLong());
        assertEquals("You are support v2", version1.get("systemPrompt").asText());
        assertEquals("pilot-admin", version1.get("publishedBy").asText());
        assertEquals(List.of("mcp_echo", "orders_read"),
            json.convertValue(version1.get("tools"), List.class));

        HttpResponse<String> publishedAgain = send("POST", "/console/api/agents/agent-a/publish",
            adminCookie, csrf, "{\"revision\":2}");
        assertEquals(409, publishedAgain.statusCode());

        HttpResponse<String> versions = send("GET", "/console/api/agents/agent-a/versions",
            adminCookie, null, null);
        assertEquals(200, versions.statusCode());
        assertEquals(1, json.readTree(versions.body()).get("items").size());

        HttpResponse<String> savedV2 = send("PUT", "/console/api/agents/agent-a/draft",
            adminCookie, csrf,
            "{\"revision\":2,\"name\":\"Support 3\",\"description\":\"d3\","
                + "\"systemPrompt\":\"You are support v3\",\"modelRef\":\"default\","
                + "\"tools\":[]}");
        assertEquals(200, savedV2.statusCode(), savedV2.body());
        HttpResponse<String> publishedV2 = send("POST", "/console/api/agents/agent-a/publish",
            adminCookie, csrf, "{\"revision\":3}");
        assertEquals(200, publishedV2.statusCode(), publishedV2.body());
        assertEquals(2, json.readTree(publishedV2.body()).get("version").asLong());

        HttpResponse<String> restored = send("POST",
            "/console/api/agents/agent-a/versions/1/restore-draft",
            adminCookie, csrf, "{\"revision\":3}");
        assertEquals(200, restored.statusCode(), restored.body());
        JsonNode restoredJson = json.readTree(restored.body());
        assertEquals("Support 2", restoredJson.get("draft").get("name").asText());
        assertEquals(4, restoredJson.get("draft").get("revision").asLong());
        assertEquals(2, restoredJson.get("published").get("version").asLong());
        HttpResponse<String> publishedV3 = send("POST", "/console/api/agents/agent-a/publish",
            adminCookie, csrf, "{\"revision\":4}");
        assertEquals(200, publishedV3.statusCode(), publishedV3.body());
        assertEquals(3, json.readTree(publishedV3.body()).get("version").asLong());

        HttpResponse<String> writeTool = send("POST", "/console/api/agents", adminCookie, csrf,
            "{\"agentId\":\"agent-b\",\"name\":\"Unsafe\",\"description\":\"\","
                + "\"systemPrompt\":\"Unsafe\",\"modelRef\":\"default\","
                + "\"tools\":[\"refund_write\"]}");
        assertEquals(201, writeTool.statusCode(), writeTool.body());
        HttpResponse<String> rejectedPublish = send("POST",
            "/console/api/agents/agent-b/publish", adminCookie, csrf, "{\"revision\":1}");
        assertEquals(400, rejectedPublish.statusCode());
        assertTrue(send("GET", "/console/api/agents/agent-b/versions",
            adminCookie, null, null).body().contains("\"items\":[]"));

        HttpResponse<String> tools = send("GET",
            "/console/api/agents/agent-a/tools?query=orders", adminCookie, null, null);
        assertEquals(200, tools.statusCode(), tools.body());
        JsonNode toolItems = json.readTree(tools.body()).get("items");
        assertEquals(1, toolItems.size());
        assertTrue(toolItems.get(0).get("bindable").asBoolean());
        HttpResponse<String> writeCatalog = send("GET",
            "/console/api/agents/agent-a/tools?query=write", adminCookie, null, null);
        assertEquals(false, json.readTree(writeCatalog.body()).get("items").get(0)
            .get("bindable").asBoolean());

        HttpResponse<String> workspace = send("GET", "/console/api/workspace",
            adminCookie, null, null);
        assertEquals(200, workspace.statusCode(), workspace.body());
        JsonNode workspaceJson = json.readTree(workspace.body());
        assertEquals(TENANT, workspaceJson.get("tenantId").asText());
        assertEquals(WORKSPACE, workspaceJson.get("workspaceId").asText());
        assertTrue(workspaceJson.get("modelOptions").size() >= 1);
        assertEquals(workspaceJson.get("modelOptions").size(),
            workspaceJson.get("modelDetails").size());
        assertTrue(workspaceJson.get("modelDetails").get(0).get("ref").asText().length() > 0);
        assertTrue(workspaceJson.get("modelDetails").get(0).get("displayName").asText().length() > 0);
        assertFalse(workspaceJson.get("modelDetails").toString().contains("apiKey"));
        assertFalse(workspaceJson.toString().contains(ADMIN_KEY));
        assertTrue(workspaceJson.get("health").get("databaseReachable").asBoolean());
        assertTrue(workspaceJson.get("connectors").get("httpReadOnlyTools").asInt() >= 1);
        assertTrue(workspaceJson.get("connectors").get("mcpReadOnlyTools").asInt() >= 1);

        // Out-of-scope resources return 404, even for an authenticated session.
        AgentService agentService = context.getBean(AgentService.class);
        agentService.create("tenant-other", "workspace-other", "foreign", "admin",
            new com.agentx.platform.core.agent.AgentDraftInput(
                "Foreign", "", "Foreign prompt", "default", List.of()));
        assertEquals(404, send("GET", "/console/api/agents/foreign",
            adminCookie, null, null).statusCode());
        assertEquals(404, send("PUT", "/console/api/agents/foreign/draft",
            adminCookie, csrf,
            "{\"revision\":1,\"name\":\"x\",\"description\":\"\","
                + "\"systemPrompt\":\"x\",\"modelRef\":\"default\",\"tools\":[]}").statusCode());

        // Debug identity is a short-lived embed token, scoped and without approver roles.
        HttpResponse<String> debugTokenResponse = send("POST",
            "/console/api/agents/agent-a/debug-token", adminCookie, csrf, "");
        assertEquals(200, debugTokenResponse.statusCode(), debugTokenResponse.body());
        String debugToken = json.readTree(debugTokenResponse.body()).get("token").asText();
        assertFalse(debugToken.contains(ADMIN_KEY));
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        Principal debugPrincipal = tokens.verify(debugToken);
        assertEquals(TENANT, debugPrincipal.tenantId());
        assertEquals(WORKSPACE, debugPrincipal.workspaceId());
        assertEquals("agent-a", debugPrincipal.agentId());
        assertTrue(debugPrincipal.externalUserId().startsWith("console-debug:"));
        assertTrue(debugPrincipal.roles().isEmpty());

        HttpResponse<String> debugSession = sendBearer("POST", "/v1/sessions", debugToken,
            "{\"title\":\"Debug\"}");
        assertEquals(200, debugSession.statusCode(), debugSession.body());
        String debugSessionId = json.readTree(debugSession.body()).get("sessionId").asText();
        HttpResponse<String> run1 = sendBearer("POST",
            "/v1/sessions/" + debugSessionId + "/runs", debugToken,
            "{\"message\":\"hello\"}", "debug-1");
        assertEquals(202, run1.statusCode(), run1.body());
        String run1Id = json.readTree(run1.body()).get("runId").asText();
        assertEquals(3L, json.readTree(run1.body()).get("agentVersion").asLong());

        HttpResponse<String> savedV4 = send("PUT", "/console/api/agents/agent-a/draft",
            adminCookie, csrf,
            "{\"revision\":4,\"name\":\"Support 4\",\"description\":\"d4\","
                + "\"systemPrompt\":\"You are support v4\",\"modelRef\":\"default\","
                + "\"tools\":[\"mcp_echo\"]}");
        assertEquals(200, savedV4.statusCode(), savedV4.body());
        HttpResponse<String> publishedV4 = send("POST", "/console/api/agents/agent-a/publish",
            adminCookie, csrf, "{\"revision\":5}");
        assertEquals(200, publishedV4.statusCode(), publishedV4.body());
        assertEquals(4, json.readTree(publishedV4.body()).get("version").asLong());

        HttpResponse<String> run2 = sendBearer("POST",
            "/v1/sessions/" + debugSessionId + "/runs", debugToken,
            "{\"message\":\"second\"}", "debug-2");
        assertEquals(202, run2.statusCode(), run2.body());
        assertEquals(4L, json.readTree(run2.body()).get("agentVersion").asLong());
        HttpResponse<String> replay = sendBearer("POST",
            "/v1/sessions/" + debugSessionId + "/runs", debugToken,
            "{\"message\":\"hello\"}", "debug-1");
        assertEquals(200, replay.statusCode(), replay.body());
        assertEquals(run1Id, json.readTree(replay.body()).get("runId").asText());
        assertEquals(3L, json.readTree(replay.body()).get("agentVersion").asLong());

        // Platform admin cannot use the approval identity.
        assertEquals(401, send("POST", "/console/api/approvals/token",
            adminCookie, csrf, "").statusCode());
        HttpResponse<String> approverLogin = send("POST",
            "/console/api/auth/approver/login", null, null,
            "{\"username\":\"" + APPROVER_USERNAME + "\",\"password\":\""
                + APPROVER_PASSWORD + "\"}");
        assertEquals(200, approverLogin.statusCode(), approverLogin.body());
        String approverSetCookie = approverLogin.headers()
            .firstValue("Set-Cookie").orElseThrow();
        String approverCookie = approverSetCookie.split(";", 2)[0];
        assertTrue(approverCookie.startsWith("AGENTX_CONSOLE_APPROVER_SESSION="));
        JsonNode approverSession = json.readTree(approverLogin.body());
        String approverCsrf = approverSession.get("csrfToken").asText();
        assertEquals(401, send("GET", "/console/api/agents", approverCookie, null, null)
            .statusCode());
        HttpResponse<String> approverTokenResponse = send("POST",
            "/console/api/approvals/token", approverCookie, approverCsrf, "");
        assertEquals(200, approverTokenResponse.statusCode(), approverTokenResponse.body());
        String approverToken = json.readTree(approverTokenResponse.body())
            .get("token").asText();
        Principal approverPrincipal = tokens.verify(approverToken);
        assertEquals("approver-1", approverPrincipal.externalUserId());
        assertTrue(approverPrincipal.roles().contains("approver"));
        assertFalse(approverPrincipal.roles().contains("auditor"));
        assertEquals(403, send("POST", "/console/api/approvals/token",
            approverCookie, "wrong-csrf", "").statusCode());

        // Logout invalidates the session; replaying the old cookie is unauthenticated.
        assertEquals(204, send("POST", "/console/api/auth/logout",
            adminCookie, csrf, "").statusCode());
        assertEquals(401, send("GET", "/console/api/auth/session",
            adminCookie, null, null).statusCode());
        assertEquals(401, send("GET", "/console/api/agents",
            adminCookie, null, null).statusCode());
    }

    @Test
    void consoleExecutionWrapperUsesOnlyApproverIdentityAndRequiresCsrf() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String executionId = "wxe_console_" + suffix;
        String approvalId = "apr_console_" + suffix;
        Instant now = Instant.now();
        WriteExecutionStore executions = context.getBean(WriteExecutionStore.class);
        WriteExecutionRecord pending = WriteExecutionRecord.pending(
            executionId, approvalId, "run_console_" + suffix, "call_console_" + suffix,
            "synthetic_write_note", TENANT, WORKSPACE, "agent-a", "alice", now);
        assertTrue(executions.begin(pending, now));
        executions.finish(
            executionId, WriteExecutionStatus.UNKNOWN_OUTCOME, null,
            ToolFailureKind.TIMEOUT, now.plusSeconds(1));

        String path = "/console/api/approvals/executions";
        assertEquals(401, send("GET", path, null, null, null).statusCode());

        HttpResponse<String> adminLogin = send("POST", "/console/api/auth/login",
            null, null,
            "{\"username\":\"" + ADMIN_USERNAME + "\",\"password\":\""
                + ADMIN_PASSWORD + "\"}");
        assertEquals(200, adminLogin.statusCode(), adminLogin.body());
        String adminCookie = adminLogin.headers().firstValue("Set-Cookie")
            .orElseThrow().split(";", 2)[0];
        String adminCsrf = json.readTree(adminLogin.body())
            .get("csrfToken").asText();
        assertEquals(401, send("GET", path, adminCookie, null, null).statusCode(),
            "the administrator session is not an approver identity");

        HttpResponse<String> approverLogin = send("POST",
            "/console/api/auth/approver/login", null, null,
            "{\"username\":\"" + APPROVER_USERNAME + "\",\"password\":\""
                + APPROVER_PASSWORD + "\"}");
        assertEquals(200, approverLogin.statusCode(), approverLogin.body());
        String approverCookie = approverLogin.headers().firstValue("Set-Cookie")
            .orElseThrow().split(";", 2)[0];
        String approverCsrf = json.readTree(approverLogin.body())
            .get("csrfToken").asText();

        HttpResponse<String> list = send("GET", path, approverCookie, null, null);
        assertEquals(200, list.statusCode(), list.body());
        assertTrue(list.body().contains("\"executionId\":\"" + executionId + "\""));
        assertTrue(list.body().contains("\"failureClass\":\"timeout\""));
        assertFalse(list.body().contains("arguments"));
        assertFalse(list.body().contains("admin"));

        String resolve = path + "/" + executionId + "/resolve";
        String body = "{\"outcome\":\"failed\",\"note\":\"upstream confirmed no draft\"}";
        assertEquals(403, send("POST", resolve, approverCookie, null, body).statusCode());
        assertEquals(403, send("POST", resolve, approverCookie, "wrong-csrf", body).statusCode());
        assertEquals(401, send("POST", resolve, adminCookie, adminCsrf, body).statusCode());
        HttpResponse<String> resolved = send(
            "POST", resolve, approverCookie, approverCsrf, body);
        assertEquals(200, resolved.statusCode(), resolved.body());
        JsonNode result = json.readTree(resolved.body());
        assertEquals("resolved_failed", result.get("status").asText());
        assertEquals("approver-1", result.get("resolvedBy").asText());
        assertEquals("upstream confirmed no draft",
            result.get("resolutionNote").asText());
        assertEquals(1, result.get("attemptCount").asInt());
        WriteExecutionRecord persisted = executions.findById(executionId).orElseThrow();
        assertEquals(WriteExecutionStatus.RESOLVED_FAILED, persisted.status());
        assertEquals(1, persisted.attemptCount());
    }

    @Test
    void consoleCanSelectAndPublishTheSecondModelRefAndShowSafeMetadata() throws Exception {
        HttpResponse<String> login = send("POST", "/console/api/auth/login",
            null, null,
            "{\"username\":\"" + ADMIN_USERNAME + "\",\"password\":\""
                + ADMIN_PASSWORD + "\"}");
        assertEquals(200, login.statusCode(), login.body());
        String adminCookie = login.headers().firstValue("Set-Cookie")
            .orElseThrow().split(";", 2)[0];
        String csrf = json.readTree(login.body()).get("csrfToken").asText();

        HttpResponse<String> workspace = send(
            "GET", "/console/api/workspace", adminCookie, null, null);
        assertEquals(200, workspace.statusCode(), workspace.body());
        JsonNode workspaceJson = json.readTree(workspace.body());
        assertEquals(2, workspaceJson.get("modelOptions").size());
        assertEquals("default", workspaceJson.get("modelOptions").get(0).asText());
        assertEquals("fast", workspaceJson.get("modelOptions").get(1).asText());
        JsonNode details = workspaceJson.get("modelDetails");
        assertEquals(2, details.size());
        assertEquals("Fast Model", details.get(1).get("displayName").asText());
        assertEquals("Low latency model", details.get(1).get("description").asText());
        assertFalse(workspace.body().contains("apiKey"));
        assertFalse(workspace.body().contains("DASHSCOPE_API_KEY"));

        String agentId = "agent-fast-" + UUID.randomUUID().toString().substring(0, 8);
        HttpResponse<String> created = send("POST", "/console/api/agents",
            adminCookie, csrf,
            "{\"agentId\":\"" + agentId + "\",\"name\":\"Fast support\","
                + "\"description\":\"fast model agent\",\"systemPrompt\":\"Be fast\","
                + "\"modelRef\":\"fast\",\"tools\":[]}");
        assertEquals(201, created.statusCode(), created.body());
        assertEquals("fast",
            json.readTree(created.body()).get("draft").get("modelRef").asText());

        HttpResponse<String> published = send("POST",
            "/console/api/agents/" + agentId + "/publish",
            adminCookie, csrf, "{\"revision\":1}");
        assertEquals(200, published.statusCode(), published.body());
        JsonNode version = json.readTree(published.body());
        assertEquals(1, version.get("version").asLong());
        assertEquals("fast", version.get("modelRef").asText());

        HttpResponse<String> history = send("GET",
            "/console/api/agents/" + agentId + "/versions",
            adminCookie, null, null);
        assertEquals(200, history.statusCode(), history.body());
        JsonNode versions = json.readTree(history.body()).get("items");
        assertEquals(1, versions.size());
        assertEquals("fast", versions.get(0).get("modelRef").asText());
        assertFalse(history.body().contains("DASHSCOPE_API_KEY"));
        assertFalse(history.body().contains(ADMIN_KEY));
    }

    private HttpResponse<String> send(
        String method, String path, String cookie, String csrf, String body
    ) throws Exception {
        return sendWithOrigin(method, path, cookie, csrf, body, baseUrl);
    }

    private HttpResponse<String> sendWithOrigin(
        String method, String path, String cookie, String csrf, String body, String origin
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .timeout(java.time.Duration.ofSeconds(15))
            .header("Origin", origin);
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        if (csrf != null) {
            builder.header("X-AgentX-CSRF-Token", csrf);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> sendBearer(
        String method, String path, String token, String body
    ) throws Exception {
        return sendBearer(method, path, token, body, null);
    }

    private HttpResponse<String> sendBearer(
        String method, String path, String token, String body, String idempotencyKey
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .timeout(java.time.Duration.ofSeconds(15))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json");
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        builder.method(method, body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
