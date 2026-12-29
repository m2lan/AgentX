package com.agentx.platform.server;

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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleRbacAuditTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "console", "rbac", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "console", "rbac", "admin", "key", "0123456789", "abcdef");
    private static final String TENANT = "tenant-rbac";
    private static final String WORKSPACE = "workspace-rbac";
    private static final String OTHER_TENANT = "tenant-rbac-other";
    private static final String OTHER_WORKSPACE = "workspace-rbac-other";
    private static final String PLATFORM_USER = "platform-a";
    private static final String WORKSPACE_USER = "workspace-admin-a";
    private static final String AUDITOR_USER = "auditor-a";
    private static final String OTHER_USER = "workspace-admin-b";
    private static final String APPROVER_ADMIN = "approver-admin";
    private static final String PASSWORD = "console-admin-password-2026";
    private static final String OTHER_PASSWORD = "console-approver-password-2026";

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
            "--agentx.console.enabled=true",
            "--agentx.console.admins[0].username=" + PLATFORM_USER,
            "--agentx.console.admins[0].password=" + PASSWORD,
            "--agentx.console.admins[0].tenant-id=" + TENANT,
            "--agentx.console.admins[0].workspace-id=" + WORKSPACE,
            "--agentx.console.admins[0].roles[0]=platform_admin",
            "--agentx.console.admins[1].username=" + WORKSPACE_USER,
            "--agentx.console.admins[1].password=" + PASSWORD,
            "--agentx.console.admins[1].tenant-id=" + TENANT,
            "--agentx.console.admins[1].workspace-id=" + WORKSPACE,
            "--agentx.console.admins[1].roles[0]=workspace_admin",
            "--agentx.console.admins[2].username=" + AUDITOR_USER,
            "--agentx.console.admins[2].password=" + PASSWORD,
            "--agentx.console.admins[2].tenant-id=" + TENANT,
            "--agentx.console.admins[2].workspace-id=" + WORKSPACE,
            "--agentx.console.admins[2].roles[0]=auditor",
            "--agentx.console.admins[3].username=" + OTHER_USER,
            "--agentx.console.admins[3].password=" + OTHER_PASSWORD,
            "--agentx.console.admins[3].tenant-id=" + OTHER_TENANT,
            "--agentx.console.admins[3].workspace-id=" + OTHER_WORKSPACE,
            "--agentx.console.admins[3].roles[0]=workspace_admin",
            "--agentx.console.admins[4].username=" + APPROVER_ADMIN,
            "--agentx.console.admins[4].password=" + PASSWORD,
            "--agentx.console.admins[4].tenant-id=" + TENANT,
            "--agentx.console.admins[4].workspace-id=" + WORKSPACE,
            "--agentx.console.admins[4].roles[0]=approver",
            "--spring.datasource.url=jdbc:h2:mem:console_rbac_audit;MODE=PostgreSQL;"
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
    void workspaceAdminCannotCrossScopeAndAuditorIsReadOnly() throws Exception {
        Session workspaceAdmin = login(WORKSPACE_USER, PASSWORD);
        Session auditor = login(AUDITOR_USER, PASSWORD);
        Session other = login(OTHER_USER, OTHER_PASSWORD);
        Session approverAdmin = login(APPROVER_ADMIN, PASSWORD);
        String agentId = "agent-rbac-" + UUID.randomUUID().toString().substring(0, 8);

        HttpResponse<String> created = send("POST", "/console/api/agents",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(),
            createBody(agentId, "visible prompt"));
        assertEquals(201, created.statusCode(), created.body());

        assertEquals(404, send("GET", "/console/api/agents/" + agentId,
            other.cookie(), null, null).statusCode());
        assertEquals(404, send("PUT", "/console/api/agents/" + agentId + "/draft",
            other.cookie(), other.csrf(), updateBody(agentId, 1)).statusCode());
        assertEquals(404, send("POST", "/console/api/agents/" + agentId + "/publish",
            other.cookie(), other.csrf(), "{\"revision\":1}").statusCode());

        HttpResponse<String> auditorList = send("GET", "/console/api/agents",
            auditor.cookie(), null, null);
        assertEquals(200, auditorList.statusCode(), auditorList.body());
        assertTrue(auditorList.body().contains(agentId));
        assertEquals(200, send("GET", "/console/api/agents/" + agentId,
            auditor.cookie(), null, null).statusCode());
        assertEquals(200, send("GET", "/console/api/workspace",
            auditor.cookie(), null, null).statusCode());
        assertEquals(403, send("POST", "/console/api/agents",
            auditor.cookie(), auditor.csrf(), createBody("auditor-denied", "x")).statusCode());
        assertEquals(403, send("PUT", "/console/api/agents/" + agentId + "/draft",
            auditor.cookie(), auditor.csrf(), updateBody(agentId, 1)).statusCode());
        assertEquals(403, send("POST", "/console/api/agents/" + agentId + "/publish",
            auditor.cookie(), auditor.csrf(), "{\"revision\":1}").statusCode());
        assertEquals(403, send("POST", "/console/api/agents/" + agentId + "/debug-token",
            auditor.cookie(), auditor.csrf(), "").statusCode());

        assertEquals(200, send("GET", "/console/api/agents",
            approverAdmin.cookie(), null, null).statusCode());
        assertEquals(403, send("POST", "/console/api/agents",
            approverAdmin.cookie(), approverAdmin.csrf(),
            createBody("approver-denied", "x")).statusCode());
        assertEquals(401, send("GET", "/console/api/approvals/executions",
            approverAdmin.cookie(), null, null).statusCode(),
            "an admin session does not become an approver cookie");

        HttpResponse<String> audit = send("GET", "/console/api/audit",
            auditor.cookie(), null, null);
        assertEquals(200, audit.statusCode(), audit.body());
        assertTrue(audit.body().contains("agent.create"));
        assertTrue(audit.body().contains(agentId));
        assertTrue(audit.body().contains(WORKSPACE_USER));
        assertFalse(audit.body().contains(OTHER_TENANT));
    }

    @Test
    void auditCoversCreateUpdatePublishLogoutAndNeverStoresSensitiveInput() throws Exception {
        Session workspaceAdmin = login(WORKSPACE_USER, PASSWORD);
        Session auditor = login(AUDITOR_USER, PASSWORD);
        String agentId = "agent-audit-" + UUID.randomUUID().toString().substring(0, 8);
        String secretPrompt = "TOP-SECRET-PROMPT-" + UUID.randomUUID();
        String createBody = "{\"agentId\":\"" + agentId + "\",\"name\":\"Audit agent\","
            + "\"description\":\"audit\",\"systemPrompt\":\"" + secretPrompt + "\","
            + "\"modelRef\":\"default\",\"tools\":[]}";
        assertEquals(201, send("POST", "/console/api/agents",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), createBody).statusCode());
        assertEquals(200, send("PUT", "/console/api/agents/" + agentId + "/draft",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(),
            "{\"revision\":1,\"name\":\"Audit agent v2\",\"description\":\"audit\","
                + "\"systemPrompt\":\"" + secretPrompt + " v2\","
                + "\"modelRef\":\"default\",\"tools\":[]}").statusCode());
        assertEquals(200, send("POST", "/console/api/agents/" + agentId + "/publish",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), "{\"revision\":2}").statusCode());
        assertEquals(200, send("POST", "/console/api/agents/" + agentId
                + "/versions/1/restore-draft",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), "{\"revision\":2}").statusCode());

        HttpResponse<String> audit = send("GET", "/console/api/audit?limit=50",
            auditor.cookie(), null, null);
        assertEquals(200, audit.statusCode(), audit.body());
        JsonNode jsonAudit = json.readTree(audit.body());
        JsonNode items = jsonAudit.get("items");
        assertTrue(containsAction(items, "agent.create"));
        assertTrue(containsAction(items, "agent.update_draft"));
        assertTrue(containsAction(items, "agent.publish"));
        assertTrue(containsAction(items, "agent.restore_version"));
        assertTrue(containsAction(items, "login"));
        assertTrue(audit.body().contains(agentId));
        assertTrue(audit.body().contains(WORKSPACE_USER));
        assertTrue(audit.body().contains("workspace_admin"));
        assertTrue(audit.body().contains("\"result\":\"success\""));

        assertFalse(audit.body().contains(secretPrompt), "prompt text must not enter audit");
        assertFalse(audit.body().contains(PASSWORD));
        assertFalse(audit.body().contains(workspaceAdmin.csrf()));
        assertFalse(audit.body().contains(workspaceAdmin.cookie().split("=", 2)[1]));
        assertFalse(audit.body().contains(ADMIN_KEY));

        assertEquals(403, send("POST", "/console/api/agents",
            auditor.cookie(), auditor.csrf(), createBody("blocked", "x")).statusCode());
        assertEquals(204, send("POST", "/console/api/auth/logout",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), "").statusCode());
        HttpResponse<String> afterLogout = send("GET", "/console/api/audit?limit=1",
            auditor.cookie(), null, null);
        assertEquals(200, afterLogout.statusCode(), afterLogout.body());
        assertTrue(afterLogout.body().contains("logout"));
        JsonNode page = json.readTree(afterLogout.body());
        assertEquals(1, page.get("items").size());
        assertTrue(page.get("nextCursor").isTextual());
        assertEquals(400, send("GET", "/console/api/audit?limit=201",
            auditor.cookie(), null, null).statusCode());
        assertEquals(400, send("GET", "/console/api/audit?cursor=bad",
            auditor.cookie(), null, null).statusCode());
    }

    @Test
    void policyVersionsPublishSimulateRollbackAndRequirePlatformAdmin() throws Exception {
        Session platform = login(PLATFORM_USER, PASSWORD);
        Session workspaceAdmin = login(WORKSPACE_USER, PASSWORD);
        Session auditor = login(AUDITOR_USER, PASSWORD);

        assertEquals(200, send("GET", "/console/api/connector-access-policy",
            auditor.cookie(), null, null).statusCode());
        assertEquals(403, send("PUT", "/console/api/connector-access-policy/draft",
            auditor.cookie(), auditor.csrf(),
            "{\"revision\":0,\"defaultEffect\":\"allow\",\"rules\":[]}").statusCode());
        assertEquals(403, send("PUT", "/console/api/connector-access-policy/draft",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(),
            "{\"revision\":0,\"defaultEffect\":\"allow\",\"rules\":[]}").statusCode());

        HttpResponse<String> created = send("PUT", "/console/api/connector-access-policy/draft",
            platform.cookie(), platform.csrf(),
            "{\"revision\":0,\"defaultEffect\":\"allow\",\"rules\":[]}");
        assertEquals(200, created.statusCode(), created.body());
        assertEquals(1, json.readTree(created.body()).get("state").get("revision").asLong());

        HttpResponse<String> published1 = send("POST",
            "/console/api/connector-access-policy/publish",
            platform.cookie(), platform.csrf(), "{\"revision\":1}");
        assertEquals(200, published1.statusCode(), published1.body());
        assertEquals(1, json.readTree(published1.body()).get("published").get("version").asLong());

        HttpResponse<String> saved2 = send("PUT", "/console/api/connector-access-policy/draft",
            platform.cookie(), platform.csrf(),
            "{\"revision\":1,\"defaultEffect\":\"allow\",\"rules\":["
                + "{\"tool\":\"orders_read\",\"access\":\"read\",\"effect\":\"deny\"}]}");
        assertEquals(200, saved2.statusCode(), saved2.body());
        assertEquals(2, json.readTree(saved2.body()).get("state").get("revision").asLong());

        HttpResponse<String> published2 = send("POST",
            "/console/api/connector-access-policy/publish",
            platform.cookie(), platform.csrf(), "{\"revision\":2}");
        assertEquals(200, published2.statusCode(), published2.body());
        assertEquals(2, json.readTree(published2.body()).get("published").get("version").asLong());
        assertEquals(2, json.readTree(published2.body()).get("versions").size());

        HttpResponse<String> denied = send("POST",
            "/console/api/connector-access-policy/simulate",
            auditor.cookie(), null,
            "{\"toolName\":\"orders_read\",\"access\":\"read\","
                + "\"agentId\":\"agent-policy\",\"externalUserId\":\"alice\","
                + "\"roles\":[\"analyst\"]}");
        assertEquals(200, denied.statusCode(), denied.body());
        assertFalse(json.readTree(denied.body()).get("allowed").asBoolean());

        HttpResponse<String> rolledBack = send("POST",
            "/console/api/connector-access-policy/versions/1/rollback",
            platform.cookie(), platform.csrf(),
            "{\"expectedPublishedVersion\":2}");
        assertEquals(200, rolledBack.statusCode(), rolledBack.body());
        assertEquals(3, json.readTree(rolledBack.body()).get("published").get("version").asLong());
        assertEquals(3, json.readTree(rolledBack.body()).get("versions").size());

        HttpResponse<String> allowed = send("POST",
            "/console/api/connector-access-policy/simulate",
            auditor.cookie(), null,
            "{\"version\":3,\"toolName\":\"orders_read\",\"access\":\"read\","
                + "\"agentId\":\"agent-policy\",\"externalUserId\":\"alice\","
                + "\"roles\":[\"analyst\"]}");
        assertEquals(200, allowed.statusCode(), allowed.body());
        assertTrue(json.readTree(allowed.body()).get("allowed").asBoolean());

        assertEquals(409, send("POST",
            "/console/api/connector-access-policy/versions/2/rollback",
            platform.cookie(), platform.csrf(),
            "{\"expectedPublishedVersion\":2}").statusCode());

        HttpResponse<String> audit = send("GET", "/console/api/audit?limit=100",
            auditor.cookie(), null, null);
        assertEquals(200, audit.statusCode(), audit.body());
        assertTrue(audit.body().contains("policy.change"));
        assertTrue(audit.body().contains("connector_access_policy"));
    }

    @Test
    void archivedAgentRejectsNewRunsButKeepsHistoricalRunAndVersionsReadable() throws Exception {
        Session workspaceAdmin = login(WORKSPACE_USER, PASSWORD);
        Session auditor = login(AUDITOR_USER, PASSWORD);
        String agentId = "agent-archive-" + UUID.randomUUID().toString().substring(0, 8);
        assertEquals(201, send("POST", "/console/api/agents",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(),
            createBody(agentId, "lifecycle prompt")).statusCode());
        assertEquals(200, send("POST", "/console/api/agents/" + agentId + "/publish",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), "{\"revision\":1}").statusCode());
        String debugToken = json.readTree(send("POST",
            "/console/api/agents/" + agentId + "/debug-token",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), "").body()).get("token").asText();
        String sessionId = json.readTree(sendBearer("POST", "/v1/sessions",
            debugToken, "{\"title\":\"lifecycle\"}").body()).get("sessionId").asText();
        HttpResponse<String> firstRun = sendBearer("POST",
            "/v1/sessions/" + sessionId + "/runs", debugToken,
            "{\"message\":\"before archive\"}");
        assertEquals(202, firstRun.statusCode(), firstRun.body());
        String runId = json.readTree(firstRun.body()).get("runId").asText();

        HttpResponse<String> archived = send("POST",
            "/console/api/agents/" + agentId + "/archive",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), "");
        assertEquals(200, archived.statusCode(), archived.body());
        assertEquals("archived",
            json.readTree(archived.body()).get("status").asText());
        HttpResponse<String> rejectedRun = sendBearer("POST",
            "/v1/sessions/" + sessionId + "/runs", debugToken,
            "{\"message\":\"after archive\"}");
        assertEquals(409, rejectedRun.statusCode(), rejectedRun.body());
        assertTrue(rejectedRun.body().contains("Agent is archived"));
        assertEquals(200, sendBearer("GET", "/v1/runs/" + runId, debugToken, null).statusCode());
        assertEquals(200, send("GET", "/console/api/agents/" + agentId + "/versions",
            auditor.cookie(), null, null).statusCode());
        assertEquals("archived", json.readTree(send("GET",
            "/console/api/agents/" + agentId,
            auditor.cookie(), null, null).body()).get("status").asText());

        HttpResponse<String> restored = send("POST",
            "/console/api/agents/" + agentId + "/restore",
            workspaceAdmin.cookie(), workspaceAdmin.csrf(), "");
        assertEquals(200, restored.statusCode(), restored.body());
        assertEquals("active", json.readTree(restored.body()).get("status").asText());
        HttpResponse<String> afterRestore = sendBearer("POST",
            "/v1/sessions/" + sessionId + "/runs", debugToken,
            "{\"message\":\"after restore\"}");
        assertEquals(202, afterRestore.statusCode(), afterRestore.body());

        HttpResponse<String> audit = send("GET", "/console/api/audit?limit=100",
            auditor.cookie(), null, null);
        assertEquals(200, audit.statusCode(), audit.body());
        assertTrue(audit.body().contains("agent.archive"));
        assertTrue(audit.body().contains("agent.restore"));
    }

    private static boolean containsAction(JsonNode items, String action) {
        for (JsonNode item : items) {
            if (action.equals(item.get("action").asText())) {
                return true;
            }
        }
        return false;
    }

    private Session login(String username, String password) throws Exception {
        HttpResponse<String> response = send("POST", "/console/api/auth/login",
            null, null,
            "{\"username\":\"" + username + "\",\"password\":\""
                + password + "\"}");
        assertEquals(200, response.statusCode(), response.body());
        String cookie = response.headers().firstValue("Set-Cookie")
            .orElseThrow().split(";", 2)[0];
        JsonNode body = json.readTree(response.body());
        assertTrue(body.get("roles").size() >= 1);
        return new Session(cookie, body.get("csrfToken").asText());
    }

    private static String createBody(String agentId, String prompt) {
        return "{\"agentId\":\"" + agentId + "\",\"name\":\"RBAC agent\","
            + "\"description\":\"rbac\",\"systemPrompt\":\"" + prompt + "\","
            + "\"modelRef\":\"default\",\"tools\":[]}";
    }

    private static String updateBody(String agentId, long revision) {
        return "{\"revision\":" + revision + ",\"name\":\"RBAC agent v2\","
            + "\"description\":\"rbac\",\"systemPrompt\":\"updated\","
            + "\"modelRef\":\"default\",\"tools\":[]}";
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String cookie,
        String csrf,
        String body
    ) throws Exception {
        String baseUrl = "http://127.0.0.1:" + port;
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .header("Origin", baseUrl)
            .header("Accept", "application/json");
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        if (csrf != null) {
            builder.header("X-AgentX-CSRF-Token", csrf);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> sendBearer(
        String method,
        String path,
        String token,
        String body
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token)
            .header("Accept", "application/json");
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Session(String cookie, String csrf) {
    }
}
