package com.agentx.platform.knowledge;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Shared bounded JSON transport for knowledge provider clients. Redirects are
 * never followed and failures never carry upstream body text.
 */
final class BoundedJsonHttpClient {

    static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;

    private final ObjectMapper json;
    private final Duration timeout;
    private final int maxResponseBytes;
    private final HttpClient http;

    BoundedJsonHttpClient(ObjectMapper json, Duration timeout, int maxResponseBytes) {
        this.json = json;
        this.timeout = timeout;
        this.maxResponseBytes = maxResponseBytes;
        this.http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build();
    }

    JsonNode post(URI endpoint, String apiKey, Object body, String operation) {
        try {
            byte[] payload = json.writeValueAsBytes(body);
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build();
            HttpResponse<InputStream> response = http.send(
                request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream input = response.body()) {
                bytes = input.readNBytes(maxResponseBytes + 1);
            }
            if (bytes.length > maxResponseBytes) {
                throw new KnowledgeProviderException(
                    operation + " response exceeded the size limit");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new KnowledgeProviderException(
                    operation + " request was rejected (HTTP "
                        + response.statusCode() + ")");
            }
            try {
                return json.readTree(bytes);
            } catch (RuntimeException malformed) {
                throw new KnowledgeProviderException(
                    operation + " response was not valid JSON");
            }
        } catch (KnowledgeProviderException safe) {
            throw safe;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new KnowledgeProviderException(operation + " request was interrupted");
        } catch (IOException | RuntimeException failure) {
            throw new KnowledgeProviderException(operation + " request failed");
        }
    }

    static URI endpoint(
        String baseUrl,
        String suffix,
        String operation
    ) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException(
                operation + " base-url is required for a remote provider");
        }
        String value = baseUrl.strip();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (!value.endsWith(suffix)) {
            value += suffix;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(operation + " base-url is not a valid URI");
        }
        if (uri.getScheme() == null
            || !(uri.getScheme().equalsIgnoreCase("http")
                || uri.getScheme().equalsIgnoreCase("https"))
            || uri.getHost() == null
            || uri.getUserInfo() != null
            || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                operation + " base-url must be an http(s) URL without user info or fragment");
        }
        return uri;
    }
}
