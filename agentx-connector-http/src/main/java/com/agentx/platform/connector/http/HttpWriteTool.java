package com.agentx.platform.connector.http;

import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One allowlisted HTTP write tool. Execution only happens after the platform
 * approval gate returns APPROVED; this class enforces fixed endpoint/method,
 * explicit body/query mapping, response bounds and a stable idempotency header.
 */
public final class HttpWriteTool implements WriteTool {

    private static final Logger log = LoggerFactory.getLogger(HttpWriteTool.class);
    private static final int MAX_REQUEST_BODY_BYTES = 262_144;

    private final HttpWriteToolConfig config;
    private final ToolDescriptor descriptor;
    private final Map<String, Object> properties;
    private final List<String> required;
    private final String originAndBasePath;
    private final HttpClient client;
    private final ObjectMapper json = JsonMapper.builder().build();
    private final DelegatedCredentialProvider credentialProvider;

    public HttpWriteTool(HttpWriteToolConfig config) {
        this(config, null);
    }

    public HttpWriteTool(
        HttpWriteToolConfig config,
        DelegatedCredentialProvider credentialProvider
    ) {
        this.config = config;
        if (config.credentialHeader() != null && credentialProvider == null) {
            throw new IllegalArgumentException(
                "credentialHeader requires a DelegatedCredentialProvider");
        }
        this.credentialProvider = credentialProvider;
        this.descriptor = new ToolDescriptor(config.name(), config.description(), config.inputSchema());
        this.properties = HttpToolSupport.schemaProperties(config.inputSchema());
        this.required = HttpToolSupport.requiredProperties(config.inputSchema());
        HttpToolSupport.validateSchemaBasics(properties, required);
        HttpToolSupport.validateQueryParameters(config.queryParameters(), properties);
        validateBodyParameters(config, properties);
        HttpToolSupport.validateHeaders(config.headers(), null);
        HttpToolSupport.validatePathTemplate(config.pathTemplate(), properties, required);
        this.originAndBasePath = HttpToolSupport.originAndBasePath(config.baseUri());
        this.client = HttpClient.newBuilder()
            .connectTimeout(config.connectTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    @Override
    public ToolDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public ToolResult invoke(ToolInvocation invocation) {
        if (!descriptor.name().equals(invocation.toolName())) {
            return ToolResult.failure("Tool name does not match the configured tool");
        }
        Map<String, Object> arguments = invocation.arguments();
        String invalid = HttpToolSupport.validateArguments(arguments, properties, required);
        if (invalid != null) {
            return ToolResult.failure(invalid);
        }
        URI target;
        try {
            target = HttpToolSupport.buildUri(
                originAndBasePath, config.pathTemplate(), config.queryParameters(), arguments);
        } catch (HttpToolSupport.InvalidArgumentException e) {
            return ToolResult.failure(e.getMessage());
        } catch (IllegalArgumentException e) {
            return ToolResult.failure("Tool request could not be prepared");
        }
        String runId = invocation.context() == null ? "-" : invocation.context().runId();
        DelegatedCredential credential = null;
        if (config.credentialHeader() != null) {
            credential = HttpToolSupport.resolveCredential(
                credentialProvider, invocation.context(), log,
                "HTTP write tool", descriptor.name(), runId);
            if (credential == null) {
                return ToolResult.failure("No delegated credential available");
            }
        }
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                .timeout(config.requestTimeout());
            for (Map.Entry<String, String> header : config.headers().entrySet()) {
                builder.header(header.getKey(), header.getValue());
            }
            if (credential != null) {
                builder.header(config.credentialHeader(), credential.value());
            }
            builder.header(
                config.idempotencyHeader(),
                HttpToolSupport.idempotencyValue(
                    invocation.idempotencyKey(), runId, descriptor.name(), invocation.callId()));
            if (config.hasRequestBody()) {
                Map<String, Object> body = new LinkedHashMap<>();
                for (Map.Entry<String, String> mapping : config.bodyParameters().entrySet()) {
                    Object value = arguments.get(mapping.getValue());
                    if (value != null) {
                        body.put(mapping.getKey(), value);
                    }
                }
                byte[] payload = json.writeValueAsBytes(body);
                if (payload.length > MAX_REQUEST_BODY_BYTES) {
                    return ToolResult.failure("Tool request body exceeded size limit");
                }
                builder.header("Content-Type", "application/json");
                builder.method(config.method(), HttpRequest.BodyPublishers.ofByteArray(payload));
            } else {
                builder.DELETE();
            }
            request = builder.build();
        } catch (RuntimeException e) {
            log.warn("HTTP write tool {} could not build a request for run {} ({})",
                descriptor.name(), runId, e.getClass().getSimpleName());
            return ToolResult.failure("Tool request could not be prepared");
        }
        return HttpToolSupport.execute(
            client, request, config.requestTimeout(), config.maxResponseBytes(),
            log, "HTTP write tool", descriptor.name(), runId);
    }

    private static void validateBodyParameters(
        HttpWriteToolConfig config,
        Map<String, Object> properties
    ) {
        if (!config.hasRequestBody() && !config.bodyParameters().isEmpty()) {
            throw new IllegalArgumentException("DELETE tools must not declare bodyParameters");
        }
        if (config.hasRequestBody() && config.bodyParameters().isEmpty()) {
            throw new IllegalArgumentException("bodyParameters must not be empty for POST/PUT/PATCH");
        }
        for (Map.Entry<String, String> body : config.bodyParameters().entrySet()) {
            if (body.getKey() == null || body.getKey().isBlank()
                || body.getKey().indexOf('\r') >= 0 || body.getKey().indexOf('\n') >= 0) {
                throw new IllegalArgumentException("bodyParameters keys must be non-blank field names");
            }
            if (!properties.containsKey(body.getValue())) {
                throw new IllegalArgumentException(
                    "bodyParameters value is not declared in inputSchema: " + body.getValue());
            }
        }
    }
}
