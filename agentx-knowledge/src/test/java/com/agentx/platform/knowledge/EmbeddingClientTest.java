package com.agentx.platform.knowledge;

import com.agentx.platform.core.model.Reranker;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddingClientTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void mapsAuthenticatedEmbeddingRequestsAndSortsVectorsByIndex() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<JsonNode> request = new AtomicReference<>();
        start(exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            path.set(exchange.getRequestURI().getPath());
            request.set(JSON.readTree(exchange.getRequestBody()));
            return new StubResponse(200, embeddingResponse(
                "{\"index\":1,\"embedding\":[0,1,0,0,0,0,0,0]},"
                    + "{\"index\":0,\"embedding\":[1,0,0,0,0,0,0,0]}"));
        });
        OpenAiCompatibleEmbeddingClient client = new OpenAiCompatibleEmbeddingClient(
            baseUrl("/v1"), "synthetic-embedding-key", "text-embedding-test", 8,
            Duration.ofSeconds(5));

        List<float[]> vectors = client.embed(List.of("first", "second"));

        assertEquals("Bearer synthetic-embedding-key", authorization.get());
        assertEquals("/v1/embeddings", path.get());
        assertEquals("text-embedding-test", request.get().path("model").asText());
        assertEquals("first", request.get().path("input").get(0).asText());
        assertEquals(2, vectors.size());
        assertEquals(1.0f, vectors.get(0)[0]);
        assertEquals(1.0f, vectors.get(1)[1]);
        assertEquals("text-embedding-test", client.model());
        assertEquals(8, client.dimensions());
    }

    @Test
    void dimensionMismatchAndProviderErrorsNeverLeakUpstreamBody() throws Exception {
        start(exchange -> new StubResponse(
            200, embeddingResponse("{\"index\":0,\"embedding\":[1,2,3]}")));
        OpenAiCompatibleEmbeddingClient wrongDimension =
            new OpenAiCompatibleEmbeddingClient(
                baseUrl(""), "synthetic-key", "embedding-model", 8, Duration.ofSeconds(5));

        KnowledgeProviderException dimensionFailure = assertThrows(
            KnowledgeProviderException.class,
            () -> wrongDimension.embed(List.of("hello")));
        assertTrue(dimensionFailure.getMessage().contains("dimension"));
        assertFalse(dimensionFailure.getMessage().contains("1,2,3"));

        server.stop(0);
        server = null;
        start(exchange -> new StubResponse(
            502, "upstream-secret-body-should-not-leak"));
        OpenAiCompatibleEmbeddingClient rejected =
            new OpenAiCompatibleEmbeddingClient(
                baseUrl(""), "synthetic-key", "embedding-model", 8, Duration.ofSeconds(5));

        KnowledgeProviderException providerFailure = assertThrows(
            KnowledgeProviderException.class,
            () -> rejected.embed(List.of("hello")));
        assertTrue(providerFailure.getMessage().contains("HTTP 502"));
        assertFalse(providerFailure.getMessage().contains("upstream-secret"));
    }

    @Test
    void redirectsAreNeverFollowed() throws Exception {
        AtomicInteger redirectedHits = new AtomicInteger();
        start(exchange -> {
            if (exchange.getRequestURI().getPath().endsWith("/redirected")) {
                redirectedHits.incrementAndGet();
                return new StubResponse(200, embeddingResponse(
                    "{\"index\":0,\"embedding\":[1,0,0,0,0,0,0,0]}"));
            }
            exchange.getResponseHeaders().add("Location", baseUrl("") + "/redirected");
            return new StubResponse(302, "redirect-body-secret");
        });
        OpenAiCompatibleEmbeddingClient client = new OpenAiCompatibleEmbeddingClient(
            baseUrl(""), "synthetic-key", "embedding-model", 8, Duration.ofSeconds(5));

        KnowledgeProviderException failure = assertThrows(
            KnowledgeProviderException.class, () -> client.embed(List.of("hello")));

        assertTrue(failure.getMessage().contains("HTTP 302"));
        assertFalse(failure.getMessage().contains("redirect-body-secret"));
        assertEquals(0, redirectedHits.get());
    }

    @Test
    void rerankerMapsEveryCandidateAndNormalizesScores() throws Exception {
        AtomicReference<JsonNode> request = new AtomicReference<>();
        start(exchange -> {
            request.set(JSON.readTree(exchange.getRequestBody()));
            return new StubResponse(200,
                "{\"results\":["
                    + "{\"index\":1,\"relevance_score\":1.4},"
                    + "{\"index\":0,\"relevance_score\":0.25}]}");
        });
        Reranker reranker = new OpenAiCompatibleReranker(
            baseUrl(""), "synthetic-key", "rerank-model", Duration.ofSeconds(5));

        List<Double> scores = reranker.rerank("query", List.of("one", "two"));

        assertEquals(List.of(0.25, 1.0), scores);
        assertEquals("rerank-model", reranker.model());
        assertEquals("query", request.get().path("query").asText());
        assertEquals(2, request.get().path("documents").size());
        assertEquals(2, request.get().path("top_n").asInt());
    }

    private void start(Function<HttpExchange, StubResponse> handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            StubResponse response;
            try {
                response = handler.apply(exchange);
            } catch (RuntimeException failure) {
                response = new StubResponse(500, "stub failure");
            }
            byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    private String baseUrl(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static String embeddingResponse(String data) {
        return "{\"data\":[" + data + "]}";
    }

    private record StubResponse(int status, String body) {
    }
}
