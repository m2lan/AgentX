package com.agentx.platform.connector.http;

import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Map;

/**
 * One allowlisted HTTP GET tool.
 *
 * <p>The model supplies only validated schema arguments. Scheme, host, base
 * path, method, header names and header values are fixed by configuration.
 * Redirects are never followed. Responses are bounded by byte count and status
 * errors return only a status code to the model.</p>
 */
public final class HttpReadOnlyTool implements ReadOnlyTool {

    private static final Logger log = LoggerFactory.getLogger(HttpReadOnlyTool.class);

    private final HttpReadOnlyToolConfig config;
    private final ToolDescriptor descriptor;
    private final Map<String, Object> properties;
    private final List<String> required;
    private final String originAndBasePath;
    private final HttpClient client;
    private final DelegatedCredentialProvider credentialProvider;

    public HttpReadOnlyTool(HttpReadOnlyToolConfig config) {
        this(config, null);
    }

    public HttpReadOnlyTool(
        HttpReadOnlyToolConfig config,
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
                "HTTP read-only tool", descriptor.name(), runId);
            if (credential == null) {
                return ToolResult.failure("No delegated credential available");
            }
        }
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                .timeout(config.requestTimeout())
                .GET();
            for (Map.Entry<String, String> header : config.headers().entrySet()) {
                builder.header(header.getKey(), header.getValue());
            }
            if (credential != null) {
                builder.header(config.credentialHeader(), credential.value());
            }
            request = builder.build();
        } catch (IllegalArgumentException e) {
            log.warn("HTTP read-only tool {} could not build a request for run {} ({})",
                descriptor.name(), runId, e.getClass().getSimpleName());
            return ToolResult.failure("Tool request could not be prepared");
        }
        return HttpToolSupport.execute(
            client, request, config.requestTimeout(), config.maxResponseBytes(),
            log, "HTTP read-only tool", descriptor.name(), runId);
    }
}
