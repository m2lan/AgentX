package com.agentx.platform.server.oauth;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T04:00:00Z");
    private static final ToolInvocationContext ALICE = new ToolInvocationContext(
        "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1");

    @Test
    void obtainsSharedTokenCachesItAndRefreshesBeforeExpiryOnlyForAllowedTools() throws Exception {
        try (FakeOAuthServer server = new FakeOAuthServer()) {
            MutableClock clock = new MutableClock(NOW);
            OAuthTokenService service = new OAuthTokenService(
                List.of(config(server, List.of("lookup_customer", "create_note"), 5)), clock);

            DelegatedCredential first = service.credentialFor(ALICE, "lookup_customer")
                .orElseThrow();
            assertEquals("Bearer tok-1", first.value());
            assertEquals(1, server.tokenCalls.get());
            List<OAuthTokenCacheStatus> cached = service.runtimeStatus();
            assertEquals(1, cached.size());
            assertTrue(cached.get(0).cached());
            assertEquals(NOW.plusSeconds(60), cached.get(0).expiresAt());
            assertEquals(NOW.plusSeconds(55), cached.get(0).refreshAt());
            assertEquals("Bearer tok-1",
                service.credentialFor(ALICE, "create_note").orElseThrow().value());
            assertEquals(1, server.tokenCalls.get(), "one client credential is shared by its tools");
            assertEquals(Optional.empty(), service.credentialFor(ALICE, "other_tool"));
            assertEquals(1, server.tokenCalls.get(), "an unlisted tool must not cause a token request");
            assertEquals(Optional.empty(), service.credentialFor(null, "lookup_customer"));

            String body = server.tokenBodies.get(0);
            assertTrue(body.contains("grant_type=client_credentials"), body);
            assertTrue(body.contains("scope=crm.read+crm.write"), body);
            String expectedBasic = Base64.getEncoder().encodeToString(
                "client-id:client-secret".getBytes(StandardCharsets.UTF_8));
            assertEquals("Basic " + expectedBasic, server.tokenAuthorizations.get(0));

            clock.set(NOW.plusSeconds(54));
            assertEquals("Bearer tok-1",
                service.credentialFor(ALICE, "lookup_customer").orElseThrow().value());
            assertEquals(1, server.tokenCalls.get(), "the cached token is valid before the skew");

            clock.set(NOW.plusSeconds(56));
            assertEquals("Bearer tok-2",
                service.credentialFor(ALICE, "lookup_customer").orElseThrow().value());
            assertEquals(2, server.tokenCalls.get(), "the token refreshes before expiry");
            assertTrue(server.tokenBodies.get(1).contains("grant_type=client_credentials"));
        }
    }

    @Test
    void failedOrMalformedTokenResponsesReturnEmptyAndAClientCanRecover() throws Exception {
        try (FakeOAuthServer server = new FakeOAuthServer()) {
            MutableClock clock = new MutableClock(NOW);
            OAuthTokenService service = new OAuthTokenService(
                List.of(config(server, List.of("lookup_customer"), 5)), clock);
            server.tokenStatus = 400;
            server.tokenResponse = "{\"error\":\"invalid_client\",\"detail\":\"upstream-secret\"}";

            assertEquals(Optional.empty(), service.credentialFor(ALICE, "lookup_customer"));
            assertEquals(1, server.tokenCalls.get());

            server.tokenStatus = 200;
            server.tokenResponse = null;
            assertEquals("Bearer tok-2",
                service.credentialFor(ALICE, "lookup_customer").orElseThrow().value());
            assertEquals(2, server.tokenCalls.get(), "a failed request is not cached forever");

            for (String invalid : List.of(
                "not json",
                "{}",
                "{\"access_token\":\"x\",\"token_type\":\"MAC\",\"expires_in\":60}",
                "{\"access_token\":\"x\",\"token_type\":\"Bearer\"}",
                "{\"access_token\":\"x\",\"token_type\":\"Bearer\",\"expires_in\":0}"
            )) {
                server.tokenResponse = invalid;
                OAuthTokenService fresh = new OAuthTokenService(
                    List.of(config(server, List.of("lookup_customer"), 5)), clock);
                assertEquals(Optional.empty(), fresh.credentialFor(ALICE, "lookup_customer"),
                    invalid);
            }
            server.tokenResponse = "x".repeat(70 * 1024);
            OAuthTokenService oversized = new OAuthTokenService(
                List.of(config(server, List.of("lookup_customer"), 5)), clock);
            assertEquals(Optional.empty(), oversized.credentialFor(ALICE, "lookup_customer"),
                "an oversized token response must be rejected while reading the stream");
        }
    }

    @Test
    void revocationCallsTheEndpointClearsCacheAndFailsClosedOnUpstreamError() throws Exception {
        try (FakeOAuthServer server = new FakeOAuthServer()) {
            MutableClock clock = new MutableClock(NOW);
            OAuthTokenService service = new OAuthTokenService(
                List.of(config(server, List.of("lookup_customer"), 5)), clock);

            service.revoke("crm");
            assertEquals(0, server.revokeCalls.get(), "revoking with no cached token is a no-op");

            assertEquals("Bearer tok-1",
                service.credentialFor(ALICE, "lookup_customer").orElseThrow().value());
            service.revoke("crm");

            assertEquals(1, server.revokeCalls.get());
            assertTrue(service.runtimeStatus().get(0).cached() == false);
            assertTrue(server.revokeBodies.get(0).contains("token=tok-1"),
                server.revokeBodies.get(0));
            assertTrue(server.revokeBodies.get(0).contains("token_type_hint=access_token"));
            assertEquals("Basic " + Base64.getEncoder().encodeToString(
                    "client-id:client-secret".getBytes(StandardCharsets.UTF_8)),
                server.revokeAuthorizations.get(0));
            assertEquals("Bearer tok-2",
                service.credentialFor(ALICE, "lookup_customer").orElseThrow().value(),
                "a revoked cache forces a new authorization request");
            assertEquals(2, server.tokenCalls.get());

            server.revokeStatus = 500;
            PlatformException failed = assertThrows(
                PlatformException.class, () -> service.revoke("crm"));
            assertEquals(PlatformException.Code.INTERNAL, failed.code());
            assertEquals("Bearer tok-2",
                service.credentialFor(ALICE, "lookup_customer").orElseThrow().value(),
                "a failed upstream revocation keeps the still-valid cached token");
            assertEquals(2, server.tokenCalls.get());

            assertEquals(PlatformException.Code.NOT_FOUND,
                assertThrows(PlatformException.class, () -> service.revoke("missing")).code());
        }
    }

    private static OAuthClientConfig config(
        FakeOAuthServer server,
        List<String> allowedTools,
        long skewSeconds
    ) {
        return new OAuthClientConfig(
            "crm",
            "http://127.0.0.1:" + server.port + "/token",
            "http://127.0.0.1:" + server.port + "/revoke",
            "client-id",
            "client-secret",
            List.of("crm.read", "crm.write"),
            allowedTools,
            skewSeconds,
            2_000
        );
    }

    private static final class FakeOAuthServer implements AutoCloseable {

        private final HttpServer server;
        private final int port;
        private final AtomicInteger tokenCalls = new AtomicInteger();
        private final AtomicInteger revokeCalls = new AtomicInteger();
        private final List<String> tokenBodies = new CopyOnWriteArrayList<>();
        private final List<String> tokenAuthorizations = new CopyOnWriteArrayList<>();
        private final List<String> revokeBodies = new CopyOnWriteArrayList<>();
        private final List<String> revokeAuthorizations = new CopyOnWriteArrayList<>();
        private volatile int tokenStatus = 200;
        private volatile int revokeStatus = 200;
        private volatile String tokenResponse;

        private FakeOAuthServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/token", exchange -> {
                int call;
                String response;
                synchronized (this) {
                    call = tokenCalls.incrementAndGet();
                    tokenBodies.add(readBody(exchange));
                    tokenAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
                    response = tokenResponse != null ? tokenResponse
                        : "{\"access_token\":\"tok-" + call
                            + "\",\"token_type\":\"Bearer\",\"expires_in\":60}";
                }
                respond(exchange, tokenStatus, response);
            });
            server.createContext("/revoke", exchange -> {
                synchronized (this) {
                    revokeCalls.incrementAndGet();
                    revokeBodies.add(readBody(exchange));
                    revokeAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
                }
                respond(exchange, revokeStatus, "{}");
            });
            server.start();
            port = server.getAddress().getPort();
        }

        private static String readBody(HttpExchange exchange) throws IOException {
            return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        }

        private static void respond(HttpExchange exchange, int status, String body)
            throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private static final class MutableClock extends Clock {

        private volatile Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
