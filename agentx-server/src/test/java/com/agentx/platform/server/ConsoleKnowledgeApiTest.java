package com.agentx.platform.server;

import com.agentx.platform.core.console.AdminAuditActions;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.core.console.ConsoleSession;
import com.agentx.platform.core.console.ConsoleSessionKind;
import com.agentx.platform.core.console.ConsoleSessionStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleKnowledgeApiTest {

    private static final String SIGNING_SECRET =
        "synthetic-console-knowledge-signing-secret-1234567890";
    private static final String ADMIN_KEY =
        "synthetic-console-knowledge-admin-key-1234567890";
    private static final String ADMIN_USERNAME = "knowledge-admin";
    private static final String ADMIN_PASSWORD = "synthetic-knowledge-admin-password";
    private static final String TENANT = "tenant-knowledge-console";
    private static final String WORKSPACE = "workspace-knowledge-console";
    private static ConfigurableApplicationContext context;
    private static String baseUrl;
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
            "--agentx.knowledge.enabled=true",
            "--agentx.knowledge.ingestion.enabled=false",
            "--agentx.console.enabled=true",
            "--agentx.console.admin.username=" + ADMIN_USERNAME,
            "--agentx.console.admin.password=" + ADMIN_PASSWORD,
            "--agentx.console.admin.tenant-id=" + TENANT,
            "--agentx.console.admin.workspace-id=" + WORKSPACE,
            "--spring.servlet.multipart.max-file-size=64B",
            "--spring.servlet.multipart.max-request-size=1KB",
            "--spring.datasource.url=jdbc:h2:mem:console_knowledge_api;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        );
        int port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
        baseUrl = "http://127.0.0.1:" + port;
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void consoleKnowledgeGovernanceRequiresSessionCsrfAndUpdatesOnlySafeAuditIds()
        throws Exception {
        assertEquals(401, send("GET", "/console/api/knowledge-bases", null, null,
            null, baseUrl).statusCode());

        HttpResponse<String> login = send("POST", "/console/api/auth/login",
            null, null, "{\"username\":\"" + ADMIN_USERNAME
                + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}", baseUrl);
        assertEquals(200, login.statusCode(), login.body());
        String cookie = login.headers().firstValue("Set-Cookie").orElseThrow()
            .split(";", 2)[0];
        JsonNode session = json.readTree(login.body());
        String csrf = session.get("csrfToken").asText();

        String createBody = "{\"name\":\"Orders\",\"description\":\"Order handbook\","
            + "\"maxParentChars\":1200,\"maxChildChars\":350,\"overlapChars\":40,"
            + "\"allowedRoles\":[]}";
        assertEquals(403, send("POST", "/console/api/knowledge-bases", cookie, null,
            createBody, baseUrl).statusCode(), "CSRF is required");
        assertEquals(403, send("POST", "/console/api/knowledge-bases", cookie, csrf,
            createBody, "http://evil.example").statusCode(), "Origin must match");

        HttpResponse<String> created = send("POST", "/console/api/knowledge-bases",
            cookie, csrf, createBody, baseUrl);
        assertEquals(201, created.statusCode(), created.body());
        String kbId = json.readTree(created.body()).get("kbId").asText();
        assertTrue(kbId.startsWith("kb_"));

        HttpResponse<String> missing = send(
            "GET", "/console/api/knowledge-bases/kb_missing", cookie, null, null, baseUrl);
        assertEquals(404, missing.statusCode());

        HttpResponse<String> upload = upload(kbId, cookie, csrf,
            "orders.md", "text/markdown", "order status handbook");
        assertEquals(201, upload.statusCode(), upload.body());
        String documentId = json.readTree(upload.body()).get("documentId").asText();
        assertEquals("PENDING", json.readTree(upload.body()).get("status").asText());

        HttpResponse<String> archived = send("POST",
            "/console/api/knowledge-bases/" + kbId + "/archive",
            cookie, csrf, "{}", baseUrl);
        assertEquals(200, archived.statusCode(), archived.body());
        HttpResponse<String> blocked = upload(kbId, cookie, csrf,
            "second.md", "text/markdown", "blocked while archived");
        assertEquals(409, blocked.statusCode(), blocked.body());

        HttpResponse<String> restored = send("POST",
            "/console/api/knowledge-bases/" + kbId + "/restore",
            cookie, csrf, "{}", baseUrl);
        assertEquals(200, restored.statusCode(), restored.body());

        HttpResponse<String> search = send("POST",
            "/console/api/knowledge-bases/" + kbId + "/search-test",
            cookie, csrf, "{\"query\":\"order status\",\"topK\":5}", baseUrl);
        assertEquals(200, search.statusCode(), search.body());
        assertTrue(json.readTree(search.body()).get("hits").isArray());

        assertEquals(400, send("POST",
            "/console/api/knowledge-bases/" + kbId + "/search-test",
            cookie, csrf, "{\"query\":\"order status\",\"roles\":[\"   \"]}", baseUrl)
            .statusCode());
        assertEquals(400, send("POST",
            "/console/api/knowledge-bases/" + kbId + "/search-test",
            cookie, csrf, "{\"query\":\"order status\",\"roles\":[\"bad role!\"]}", baseUrl)
            .statusCode());

        long currentRevision = json.readTree(restored.body()).get("revision").asLong();
        String updateBody = "{\"name\":\"Orders v2\",\"description\":\"Updated\","
            + "\"maxParentChars\":1200,\"maxChildChars\":350,\"overlapChars\":40,"
            + "\"allowedRoles\":[],\"expectedRevision\":" + currentRevision + "}";
        HttpResponse<String> updated = send("PUT",
            "/console/api/knowledge-bases/" + kbId,
            cookie, csrf, updateBody, baseUrl);
        assertEquals(200, updated.statusCode(), updated.body());
        assertEquals(currentRevision + 1, json.readTree(updated.body()).get("revision").asLong());
        assertEquals(409, send("PUT",
            "/console/api/knowledge-bases/" + kbId,
            cookie, csrf, updateBody, baseUrl).statusCode());

        AdminAuditService audit = context.getBean(AdminAuditService.class);
        var entries = audit.list(TENANT, WORKSPACE, 100, null).items();
        assertTrue(entries.stream().anyMatch(entry ->
            AdminAuditActions.KB_CREATE.equals(entry.action())
                && kbId.equals(entry.targetId())));
        assertTrue(entries.stream().anyMatch(entry ->
            AdminAuditActions.KB_DOC_UPLOAD.equals(entry.action())
                && documentId.equals(entry.targetId())));
        assertFalse(entries.toString().contains("order status handbook"));
        assertFalse(entries.toString().contains("blocked while archived"));
    }

    @Test
    void auditorIsReadOnlyAndOversizedUploadIsRejected() throws Exception {
        HttpResponse<String> login = send("POST", "/console/api/auth/login",
            null, null, "{\"username\":\"" + ADMIN_USERNAME
                + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}", baseUrl);
        String adminCookie = login.headers().firstValue("Set-Cookie").orElseThrow()
            .split(";", 2)[0];
        String adminCsrf = json.readTree(login.body()).get("csrfToken").asText();
        HttpResponse<String> created = send("POST", "/console/api/knowledge-bases",
            adminCookie, adminCsrf,
            "{\"name\":\"Read only\",\"description\":\"audit\",\"maxParentChars\":1200,"
                + "\"maxChildChars\":350,\"overlapChars\":40,\"allowedRoles\":[]}",
            baseUrl);
        assertEquals(201, created.statusCode(), created.body());
        String kbId = json.readTree(created.body()).get("kbId").asText();

        String cookieToken = "auditor-cookie-" + UUID.randomUUID().toString().replace("-", "");
        String storageId = "sha256:" + HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256")
                .digest(cookieToken.getBytes(StandardCharsets.UTF_8)));
        context.getBean(ConsoleSessionStore.class).create(new ConsoleSession(
            storageId, ConsoleSessionKind.ADMIN, "auditor", TENANT, WORKSPACE,
            "", "", Set.of("auditor"), "auditor-csrf",
            Instant.now(), Instant.now().plusSeconds(3600)));
        String auditorCookie = "AGENTX_CONSOLE_SESSION=" + cookieToken;

        assertEquals(200, send("GET", "/console/api/knowledge-bases",
            auditorCookie, null, null, baseUrl).statusCode());
        assertEquals(403, send("POST", "/console/api/knowledge-bases",
            auditorCookie, "auditor-csrf",
            "{\"name\":\"Denied\",\"description\":\"\",\"maxParentChars\":1200,"
                + "\"maxChildChars\":350,\"overlapChars\":40,\"allowedRoles\":[]}",
            baseUrl).statusCode());
        assertEquals(200, send("POST",
            "/console/api/knowledge-bases/" + kbId + "/search-test",
            auditorCookie, "auditor-csrf",
            "{\"query\":\"orders\",\"topK\":5}", baseUrl).statusCode());

        HttpResponse<String> oversized = upload(
            kbId, adminCookie, adminCsrf, "large.md", "text/markdown",
            "x".repeat(512));
        assertEquals(413, oversized.statusCode(), oversized.body());
    }

    private HttpResponse<String> upload(
        String kbId,
        String cookie,
        String csrf,
        String filename,
        String contentType,
        String content
    ) throws Exception {
        String boundary = "----agentx" + UUID.randomUUID().toString().replace("-", "");
        byte[] file = content.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"file\"; filename=\""
            + filename + "\"\r\n"
            + "Content-Type: " + contentType + "\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
        body.write(file);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(
                URI.create(baseUrl + "/console/api/knowledge-bases/" + kbId + "/documents"))
            .timeout(Duration.ofSeconds(15))
            .header("Cookie", cookie)
            .header("X-AgentX-CSRF-Token", csrf)
            .header("Origin", baseUrl)
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String cookie,
        String csrf,
        String body,
        String origin
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .timeout(Duration.ofSeconds(15))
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
}
