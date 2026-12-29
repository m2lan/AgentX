package com.agentx.platform.server;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two independent service instances share only a database. A console session
 * created on instance A must authenticate on instance B and logout must
 * invalidate the cookie globally.
 */
class ConsoleMultiInstanceSessionTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "console", "multi", "instance", "signing", "secret",
        "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "console", "multi", "instance", "admin", "key",
        "0123456789", "abcdef");
    private static final String ADMIN_USERNAME = "multi-admin";
    private static final String ADMIN_PASSWORD = "console-admin-password-2026";
    private static final String TENANT = "tenant-multi";
    private static final String WORKSPACE = "workspace-multi";

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void sessionCreatedOnOneInstanceAuthenticatesAndLogsOutOnTheOther() throws Exception {
        String db = "console_multi_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + db + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
            + "DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext first = start(url, "instance-a");
             ConfigurableApplicationContext second = start(url, "instance-b")) {
            String baseA = baseUrl(first);
            String baseB = baseUrl(second);
            HttpResponse<String> login = send("POST", baseA, "/console/api/auth/login",
                null, null,
                "{\"username\":\"" + ADMIN_USERNAME + "\",\"password\":\""
                    + ADMIN_PASSWORD + "\"}");
            assertEquals(200, login.statusCode(), login.body());
            String cookie = login.headers().firstValue("Set-Cookie")
                .orElseThrow().split(";", 2)[0];
            String rawCookieValue = cookie.split("=", 2)[1];
            List<String> storedIds = first.getBean(JdbcTemplate.class).queryForList(
                "SELECT session_id FROM agentx_console_session", String.class);
            assertEquals(1, storedIds.size());
            assertTrue(storedIds.get(0).startsWith("sha256:"));
            assertFalse(storedIds.get(0).equals(rawCookieValue));
            String csrf = json.readTree(login.body()).get("csrfToken").asText();

            HttpResponse<String> fromSecond = send("GET", baseB,
                "/console/api/auth/session", cookie, null, null);
            assertEquals(200, fromSecond.statusCode(), fromSecond.body());
            assertEquals(ADMIN_USERNAME,
                json.readTree(fromSecond.body()).get("username").asText());

            HttpResponse<String> logout = send("POST", baseB, "/console/api/auth/logout",
                cookie, csrf, "");
            assertEquals(204, logout.statusCode(), logout.body());
            HttpResponse<String> fromFirstAfterLogout = send("GET", baseA,
                "/console/api/auth/session", cookie, null, null);
            assertEquals(401, fromFirstAfterLogout.statusCode(), fromFirstAfterLogout.body());
            HttpResponse<String> fromSecondAfterLogout = send("GET", baseB,
                "/console/api/auth/session", cookie, null, null);
            assertEquals(401, fromSecondAfterLogout.statusCode(), fromSecondAfterLogout.body());
        }
    }

    private ConfigurableApplicationContext start(String url, String instance) {
        return new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--spring.application.name=" + instance,
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=false",
            "--agentx.console.enabled=true",
            "--agentx.console.admin.username=" + ADMIN_USERNAME,
            "--agentx.console.admin.password=" + ADMIN_PASSWORD,
            "--agentx.console.admin.tenant-id=" + TENANT,
            "--agentx.console.admin.workspace-id=" + WORKSPACE,
            "--spring.datasource.url=" + url,
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        );
    }

    private static String baseUrl(ConfigurableApplicationContext context) {
        return "http://127.0.0.1:"
            + context.getEnvironment().getProperty("local.server.port");
    }

    private HttpResponse<String> send(
        String method,
        String baseUrl,
        String path,
        String cookie,
        String csrf,
        String body
    ) throws Exception {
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
}
