package com.agentx.platform.server.console;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.server.config.OidcConsoleProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded OIDC HTTP client: discovery, Authorization Code token exchange,
 * JWKS caching and RS256/ES256 ID Token verification. Redirects are never
 * followed, every response is bounded, and upstream response bodies, tokens
 * and secrets are never logged or returned to callers in error messages.
 */
final class OidcProviderClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LOGIN_FAILED_MESSAGE = "OIDC login failed";

    private final OidcConsoleProperties properties;
    private final Clock clock;
    private final HttpClient http;
    private final String issuer;

    private volatile Discovery discovery;
    private volatile Instant discoveryFetchedAt = Instant.EPOCH;
    private final Object discoveryLock = new Object();

    private volatile List<JwkKey> keys = List.of();
    private volatile Instant jwksFetchedAt = Instant.EPOCH;
    private volatile Instant lastJwksRefresh = Instant.EPOCH;
    private final Object jwksLock = new Object();

    OidcProviderClient(OidcConsoleProperties properties, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.issuer = normalizeIssuer(properties.getIssuerUri());
        this.http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    Discovery discovery() {
        Discovery current = discovery;
        Instant now = clock.instant();
        if (current != null && now.isBefore(
            discoveryFetchedAt.plusSeconds(properties.getJwksCacheTtlSeconds()))) {
            return current;
        }
        synchronized (discoveryLock) {
            current = discovery;
            now = clock.instant();
            if (current != null && now.isBefore(
                discoveryFetchedAt.plusSeconds(properties.getJwksCacheTtlSeconds()))) {
                return current;
            }
            Discovery fetched = fetchDiscovery();
            discovery = fetched;
            discoveryFetchedAt = clock.instant();
            return fetched;
        }
    }

    String exchangeCode(
        Discovery discovery,
        String code,
        String codeVerifier,
        String redirectUri
    ) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", redirectUri);
        form.put("client_id", properties.getClientId());
        form.put("code_verifier", codeVerifier);
        if (properties.getClientSecret() != null
            && !properties.getClientSecret().isBlank()) {
            form.put("client_secret", properties.getClientSecret());
        }
        String body = formEncode(form);
        HttpRequest request = HttpRequest.newBuilder(discovery.tokenEndpoint())
            .timeout(requestTimeout())
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        String response = sendTokenRequest(request);
        JsonNode node;
        try {
            node = JSON.readTree(response);
        } catch (Exception failure) {
            throw loginFailed();
        }
        if (node == null || !node.isObject()) {
            throw loginFailed();
        }
        String idToken = text(node, "id_token");
        if (idToken == null || idToken.isBlank()) {
            throw loginFailed();
        }
        return idToken;
    }

    JsonNode verifyIdToken(Discovery discovery, String idToken, String expectedNonce) {
        if (idToken == null || idToken.isBlank()
            || idToken.length() > properties.getMaxResponseBytes()) {
            throw loginFailed();
        }
        String[] parts = idToken.split("\\.", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw loginFailed();
        }
        JsonNode header;
        JsonNode claims;
        byte[] signature;
        try {
            header = JSON.readTree(Base64.getUrlDecoder().decode(parts[0]));
            claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
            signature = Base64.getUrlDecoder().decode(parts[2]);
        } catch (Exception failure) {
            throw loginFailed();
        }
        if (header == null || !header.isObject() || claims == null || !claims.isObject()) {
            throw loginFailed();
        }
        String alg = text(header, "alg");
        if (!"RS256".equals(alg) && !"ES256".equals(alg)) {
            throw loginFailed();
        }
        if (header.has("crit") || header.has("jku") || header.has("x5u") || header.has("jwk")) {
            throw loginFailed();
        }
        String kid = text(header, "kid");
        byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
        if (!verifySignature(discovery.jwksUri(), alg, kid, signingInput, signature)) {
            throw loginFailed();
        }
        validateClaims(discovery, claims, expectedNonce);
        return claims;
    }

    private Discovery fetchDiscovery() {
        String body = getForProvider(
            URI.create(issuer + "/.well-known/openid-configuration"));
        JsonNode node;
        try {
            node = JSON.readTree(body);
        } catch (Exception failure) {
            throw unavailable();
        }
        if (node == null || !node.isObject()) {
            throw unavailable();
        }
        String advertisedIssuer = text(node, "issuer");
        if (advertisedIssuer == null
            || !normalizeIssuer(advertisedIssuer).equals(issuer)) {
            throw unavailable();
        }
        URI authorization = endpoint(text(node, "authorization_endpoint"));
        URI token = endpoint(text(node, "token_endpoint"));
        URI jwks = endpoint(text(node, "jwks_uri"));
        return new Discovery(advertisedIssuer, authorization, token, jwks);
    }

    private String getForProvider(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(requestTimeout())
            .header("Accept", "application/json")
            .GET()
            .build();
        try {
            HttpResponse<InputStream> response =
                http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw unavailable();
                }
                return readBounded(body);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException failure) {
            throw unavailable();
        }
    }

    private String sendTokenRequest(HttpRequest request) {
        try {
            HttpResponse<InputStream> response =
                http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                int status = response.statusCode();
                if (status >= 400 && status < 500) {
                    throw loginFailed();
                }
                if (status < 200 || status >= 300) {
                    throw unavailable();
                }
                return readBounded(body);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException failure) {
            throw unavailable();
        }
    }

    private String readBounded(InputStream body) throws IOException {
        int limit = properties.getMaxResponseBytes();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int total = 0;
        int read;
        while ((read = body.read(buffer)) != -1) {
            total += read;
            if (total > limit) {
                throw new IOException("OIDC response exceeds the configured bound");
            }
            output.write(buffer, 0, read);
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private List<JwkKey> currentKeys(URI jwksUri) {
        List<JwkKey> snapshot = keys;
        Instant now = clock.instant();
        if (!snapshot.isEmpty() && now.isBefore(
            jwksFetchedAt.plusSeconds(properties.getJwksCacheTtlSeconds()))) {
            return snapshot;
        }
        synchronized (jwksLock) {
            snapshot = keys;
            now = clock.instant();
            if (!snapshot.isEmpty() && now.isBefore(
                jwksFetchedAt.plusSeconds(properties.getJwksCacheTtlSeconds()))) {
                return snapshot;
            }
            try {
                List<JwkKey> fetched = fetchJwks(jwksUri);
                if (!fetched.isEmpty()) {
                    keys = List.copyOf(fetched);
                    jwksFetchedAt = clock.instant();
                    return keys;
                }
            } catch (PlatformException failure) {
                if (!keys.isEmpty()) {
                    return keys;
                }
                throw failure;
            }
            if (!keys.isEmpty()) {
                return keys;
            }
            throw unavailable();
        }
    }

    private boolean verifySignature(
        URI jwksUri,
        String alg,
        String kid,
        byte[] input,
        byte[] signature
    ) {
        List<JwkKey> candidates = matching(currentKeys(jwksUri), alg, kid);
        if (verifyAny(candidates, input, signature)) {
            return true;
        }
        if (kid != null) {
            List<JwkKey> refreshed = refreshJwksIfAllowed(jwksUri);
            if (refreshed != null) {
                return verifyAny(matching(refreshed, alg, kid), input, signature);
            }
        }
        return false;
    }

    /**
     * Bounded unknown-kid refresh: at most one forced JWKS pull per configured
     * minimum interval, preventing a token-driven amplification loop.
     */
    private List<JwkKey> refreshJwksIfAllowed(URI jwksUri) {
        synchronized (jwksLock) {
            Instant now = clock.instant();
            if (now.isBefore(lastJwksRefresh.plusSeconds(
                properties.getJwksMinRefreshSeconds()))) {
                return null;
            }
            lastJwksRefresh = now;
            try {
                List<JwkKey> fetched = fetchJwks(jwksUri);
                if (fetched.isEmpty()) {
                    return null;
                }
                keys = List.copyOf(fetched);
                jwksFetchedAt = clock.instant();
                return keys;
            } catch (PlatformException failure) {
                return null;
            }
        }
    }

    private List<JwkKey> fetchJwks(URI jwksUri) {
        String body = getForProvider(jwksUri);
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (Exception failure) {
            throw unavailable();
        }
        if (root == null || !root.isObject()) {
            throw unavailable();
        }
        JsonNode array = root.get("keys");
        if (array == null || !array.isArray()) {
            throw unavailable();
        }
        List<JwkKey> parsed = new ArrayList<>();
        for (JsonNode node : array) {
            JwkKey key = parseJwk(node);
            if (key != null) {
                parsed.add(key);
            }
        }
        return parsed;
    }

    private static JwkKey parseJwk(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        String use = text(node, "use");
        if (use != null && !"sig".equals(use)) {
            return null;
        }
        String kty = text(node, "kty");
        String kid = text(node, "kid");
        String alg = text(node, "alg");
        try {
            if ("RSA".equals(kty)) {
                if (alg != null && !"RS256".equals(alg)) {
                    return null;
                }
                String n = text(node, "n");
                String e = text(node, "e");
                if (n == null || e == null) {
                    return null;
                }
                RSAPublicKey publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(
                        new BigInteger(1, Base64.getUrlDecoder().decode(n)),
                        new BigInteger(1, Base64.getUrlDecoder().decode(e))));
                if (publicKey.getModulus().bitLength() < 2048) {
                    return null;
                }
                return new JwkKey(kid, "RS256", publicKey);
            }
            if ("EC".equals(kty)) {
                if (alg != null && !"ES256".equals(alg)) {
                    return null;
                }
                if (!"P-256".equals(text(node, "crv"))) {
                    return null;
                }
                String x = text(node, "x");
                String y = text(node, "y");
                if (x == null || y == null) {
                    return null;
                }
                byte[] xBytes = Base64.getUrlDecoder().decode(x);
                byte[] yBytes = Base64.getUrlDecoder().decode(y);
                if (xBytes.length != 32 || yBytes.length != 32) {
                    return null;
                }
                AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
                parameters.init(new ECGenParameterSpec("secp256r1"));
                ECParameterSpec spec = parameters.getParameterSpec(ECParameterSpec.class);
                ECPublicKey publicKey = (ECPublicKey) KeyFactory.getInstance("EC")
                    .generatePublic(new ECPublicKeySpec(
                        new ECPoint(new BigInteger(1, xBytes), new BigInteger(1, yBytes)),
                        spec));
                return new JwkKey(kid, "ES256", publicKey);
            }
        } catch (GeneralSecurityException | RuntimeException failure) {
            return null;
        }
        return null;
    }

    private static List<JwkKey> matching(List<JwkKey> candidates, String alg, String kid) {
        List<JwkKey> matched = new ArrayList<>();
        for (JwkKey candidate : candidates) {
            if (!alg.equals(candidate.alg())) {
                continue;
            }
            if (kid != null && !kid.equals(candidate.kid())) {
                continue;
            }
            matched.add(candidate);
        }
        return matched;
    }

    private static boolean verifyAny(List<JwkKey> candidates, byte[] input, byte[] signature) {
        for (JwkKey candidate : candidates) {
            if (verify(candidate, input, signature)) {
                return true;
            }
        }
        return false;
    }

    private static boolean verify(JwkKey candidate, byte[] input, byte[] signature) {
        try {
            if ("RS256".equals(candidate.alg())) {
                Signature verifier = Signature.getInstance("SHA256withRSA");
                verifier.initVerify(candidate.key());
                verifier.update(input);
                return verifier.verify(signature);
            }
            if ("ES256".equals(candidate.alg())) {
                byte[] der = ecdsaRawToDer(signature);
                if (der == null) {
                    return false;
                }
                Signature verifier = Signature.getInstance("SHA256withECDSA");
                verifier.initVerify(candidate.key());
                verifier.update(input);
                return verifier.verify(der);
            }
        } catch (GeneralSecurityException | RuntimeException failure) {
            return false;
        }
        return false;
    }

    private static byte[] ecdsaRawToDer(byte[] raw) {
        if (raw.length != 64) {
            return null;
        }
        try {
            byte[] r = new BigInteger(1, Arrays.copyOfRange(raw, 0, 32)).toByteArray();
            byte[] s = new BigInteger(1, Arrays.copyOfRange(raw, 32, 64)).toByteArray();
            int length = 4 + r.length + s.length;
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            output.write(0x30);
            output.write(length);
            output.write(0x02);
            output.write(r.length);
            output.write(r);
            output.write(0x02);
            output.write(s.length);
            output.write(s);
            return output.toByteArray();
        } catch (IOException failure) {
            return null;
        }
    }

    private void validateClaims(Discovery discovery, JsonNode claims, String expectedNonce) {
        Instant now = clock.instant();
        long skew = properties.getClockSkewSeconds();
        String tokenIssuer = text(claims, "iss");
        if (tokenIssuer == null
            || !normalizeIssuer(tokenIssuer).equals(normalizeIssuer(discovery.issuer()))) {
            throw loginFailed();
        }
        if (!audienceContains(claims.get("aud"))) {
            throw loginFailed();
        }
        JsonNode audience = claims.get("aud");
        if (audience != null && audience.isArray() && audience.size() > 1) {
            String azp = text(claims, "azp");
            if (azp == null || !properties.getClientId().equals(azp)) {
                throw loginFailed();
            }
        }
        Long exp = numericClaim(claims, "exp");
        if (exp == null
            || !Instant.ofEpochSecond(exp).plusSeconds(skew).isAfter(now)) {
            throw loginFailed();
        }
        Long iat = numericClaim(claims, "iat");
        if (iat == null
            || Instant.ofEpochSecond(iat).minusSeconds(skew).isAfter(now)) {
            throw loginFailed();
        }
        Long nbf = numericClaim(claims, "nbf");
        if (nbf != null && Instant.ofEpochSecond(nbf).minusSeconds(skew).isAfter(now)) {
            throw loginFailed();
        }
        String nonce = text(claims, "nonce");
        if (nonce == null || expectedNonce == null
            || !MessageDigest.isEqual(
                nonce.getBytes(StandardCharsets.UTF_8),
                expectedNonce.getBytes(StandardCharsets.UTF_8))) {
            throw loginFailed();
        }
        String subject = text(claims, "sub");
        if (subject == null || subject.isBlank()) {
            throw loginFailed();
        }
    }

    private boolean audienceContains(JsonNode audience) {
        if (audience == null) {
            return false;
        }
        if (audience.isString()) {
            return properties.getClientId().equals(audience.asString());
        }
        if (audience.isArray()) {
            for (JsonNode entry : audience) {
                if (entry.isString()
                    && properties.getClientId().equals(entry.asString())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Long numericClaim(JsonNode claims, String field) {
        JsonNode value = claims.get(field);
        if (value == null || !value.isNumber()) {
            return null;
        }
        return value.longValue();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString()) {
            return null;
        }
        String text = value.asString();
        return text.isEmpty() ? null : text;
    }

    private static String formEncode(Map<String, String> values) {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (builder.length() > 0) {
                builder.append('&');
            }
            builder.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            builder.append('=');
            builder.append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return builder.toString();
    }

    private static URI endpoint(String value) {
        if (value == null) {
            throw unavailable();
        }
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null
                ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((!scheme.equals("http") && !scheme.equals("https"))
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null) {
                throw unavailable();
            }
            return uri;
        } catch (IllegalArgumentException failure) {
            throw unavailable();
        }
    }

    private static String normalizeIssuer(String issuer) {
        if (issuer == null) {
            return "";
        }
        String trimmed = issuer.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    Duration requestTimeout() {
        return Duration.ofMillis(properties.getRequestTimeoutMs());
    }

    HttpClient httpClient() {
        return http;
    }

    private static PlatformException loginFailed() {
        return PlatformException.unauthenticated(LOGIN_FAILED_MESSAGE);
    }

    private static PlatformException unavailable() {
        return PlatformException.internal("OIDC provider is unavailable", null);
    }

    record Discovery(
        String issuer,
        URI authorizationEndpoint,
        URI tokenEndpoint,
        URI jwksUri
    ) {
    }

    private record JwkKey(String kid, String alg, PublicKey key) {
    }
}
