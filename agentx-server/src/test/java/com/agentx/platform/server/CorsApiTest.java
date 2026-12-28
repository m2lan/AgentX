package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorsApiTest {

    private static final String ORIGIN = "https://embed.example.test";
    private static final String SIGNING_SECRET = String.join(
        "-", "cors", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "cors", "test", "admin", "key", "0123456789", "abcdef");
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
            "--agentx.cors.allowed-origins[0]=" + ORIGIN,
            "--spring.datasource.url=jdbc:h2:mem:cors_api_test;MODE=PostgreSQL;"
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
    void preflightAllowsOnlyConfiguredOriginsAndEmbedHeaders() throws Exception {
        HttpResponse<String> allowed = preflight(ORIGIN, "authorization,content-type,idempotency-key");
        assertEquals(200, allowed.statusCode(), allowed.body());
        assertEquals(Optional.of(ORIGIN),
            allowed.headers().firstValue("Access-Control-Allow-Origin"));
        assertTrue(allowed.headers().firstValue("Access-Control-Allow-Methods")
            .orElse("").toUpperCase().contains("POST"));
        assertTrue(allowed.headers().firstValue("Access-Control-Allow-Headers")
            .orElse("").toLowerCase().contains("authorization"));
        assertFalse(allowed.headers().firstValue("Access-Control-Allow-Credentials").isPresent());

        assertEquals(403, preflight("https://evil.example.test", "authorization").statusCode());
        assertEquals(403, preflight(ORIGIN, "x-agentx-admin-key").statusCode());
    }

    @Test
    void exposesOnlyTheCursorResponseHeadersToAllowedOrigins() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String auditor = tokens.issue("tenant-cors", "workspace-1", "auditor-1", "agent-1",
            120, List.of("auditor")).value();
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/audit/tool-calls?limit=1"))
            .header("Authorization", "Bearer " + auditor)
            .header("Origin", ORIGIN)
            .GET()
            .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode(), response.body());
        assertEquals(Optional.of(ORIGIN),
            response.headers().firstValue("Access-Control-Allow-Origin"));
        assertTrue(
            response.headers().firstValue("Cache-Control").orElse("").contains("no-store"),
            response.headers().map().toString());
        String exposed =
            response.headers().firstValue("Access-Control-Expose-Headers").orElse("").toLowerCase();
        assertTrue(exposed.contains("x-agentx-audit-next-cursor"), exposed);
        assertTrue(exposed.contains("x-agentx-approval-next-cursor"), exposed);
        assertTrue(exposed.contains("x-agentx-session-next-cursor"), exposed);
        assertTrue(exposed.contains("x-agentx-run-next-cursor"), exposed);
        assertFalse(exposed.contains("authorization"), exposed);
        assertFalse(exposed.contains("*"), exposed);
    }

    private HttpResponse<String> preflight(String origin, String requestedHeaders) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/sessions"))
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .header("Origin", origin)
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", requestedHeaders)
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
