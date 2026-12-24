package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Explicit allowlisted HTTP connector configuration. Header values may refer
 * to environment placeholders (for example {@code ${ORDERS_API_TOKEN}});
 * resolved values are part of the configuration and are never logged.
 */
@ConfigurationProperties(prefix = "agentx.connectors.http")
public class HttpConnectorProperties {

    private boolean enabled;
    private List<Tool> tools = new ArrayList<>();
    private List<WriteTool> writeTools = new ArrayList<>();
    private List<OpenApi> openapi = new ArrayList<>();
    private List<OpenApiWrite> openapiWrite = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<Tool> getTools() {
        return tools;
    }

    public void setTools(List<Tool> tools) {
        this.tools = tools == null ? new ArrayList<>() : tools;
    }

    public List<WriteTool> getWriteTools() {
        return writeTools;
    }

    public void setWriteTools(List<WriteTool> writeTools) {
        this.writeTools = writeTools == null ? new ArrayList<>() : writeTools;
    }

    public List<OpenApi> getOpenapi() {
        return openapi;
    }

    public void setOpenapi(List<OpenApi> openapi) {
        this.openapi = openapi == null ? new ArrayList<>() : openapi;
    }

    public List<OpenApiWrite> getOpenapiWrite() {
        return openapiWrite;
    }

    public void setOpenapiWrite(List<OpenApiWrite> openapiWrite) {
        this.openapiWrite = openapiWrite == null ? new ArrayList<>() : openapiWrite;
    }

    public static class Tool {

        private String name;
        private String description;
        private String baseUrl;
        private String path;
        private Map<String, Object> inputSchema = new LinkedHashMap<>();
        private Map<String, String> query = new LinkedHashMap<>();
        private Map<String, String> headers = new LinkedHashMap<>();
        private String credentialHeader;
        private List<String> allowedTenants = new ArrayList<>();
        private List<String> allowedWorkspaces = new ArrayList<>();
        private List<String> allowedAgents = new ArrayList<>();
        private List<String> allowedUsers = new ArrayList<>();
        private List<String> allowedRoles = new ArrayList<>();
        private long connectTimeoutMs = 3_000;
        private long requestTimeoutMs = 5_000;
        private int maxResponseBytes = 65_536;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public Map<String, Object> getInputSchema() {
            return inputSchema;
        }

        public void setInputSchema(Map<String, Object> inputSchema) {
            this.inputSchema = inputSchema == null ? new LinkedHashMap<>() : inputSchema;
        }

        public Map<String, String> getQuery() {
            return query;
        }

        public void setQuery(Map<String, String> query) {
            this.query = query == null ? new LinkedHashMap<>() : query;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, String> headers) {
            this.headers = headers == null ? new LinkedHashMap<>() : headers;
        }

        public String getCredentialHeader() {
            return credentialHeader;
        }

        public void setCredentialHeader(String credentialHeader) {
            this.credentialHeader = credentialHeader;
        }

        public List<String> getAllowedTenants() {
            return allowedTenants;
        }

        public void setAllowedTenants(List<String> allowedTenants) {
            this.allowedTenants = allowedTenants == null ? new ArrayList<>() : allowedTenants;
        }

        public List<String> getAllowedWorkspaces() {
            return allowedWorkspaces;
        }

        public void setAllowedWorkspaces(List<String> allowedWorkspaces) {
            this.allowedWorkspaces = allowedWorkspaces == null ? new ArrayList<>() : allowedWorkspaces;
        }

        public List<String> getAllowedAgents() {
            return allowedAgents;
        }

        public void setAllowedAgents(List<String> allowedAgents) {
            this.allowedAgents = allowedAgents == null ? new ArrayList<>() : allowedAgents;
        }

        public List<String> getAllowedUsers() {
            return allowedUsers;
        }

        public void setAllowedUsers(List<String> allowedUsers) {
            this.allowedUsers = allowedUsers == null ? new ArrayList<>() : allowedUsers;
        }

        public List<String> getAllowedRoles() {
            return allowedRoles;
        }

        public void setAllowedRoles(List<String> allowedRoles) {
            this.allowedRoles = allowedRoles == null ? new ArrayList<>() : allowedRoles;
        }

        public long getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(long connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public long getRequestTimeoutMs() {
            return requestTimeoutMs;
        }

        public void setRequestTimeoutMs(long requestTimeoutMs) {
            this.requestTimeoutMs = requestTimeoutMs;
        }

        public int getMaxResponseBytes() {
            return maxResponseBytes;
        }

        public void setMaxResponseBytes(int maxResponseBytes) {
            this.maxResponseBytes = maxResponseBytes;
        }
    }

    /**
     * Explicit write tool configuration. Separate from {@link Tool} so a
     * read-only tool can never be converted to a write method by setting a field.
     */
    public static class WriteTool {

        private String name;
        private String description;
        private String method;
        private String baseUrl;
        private String path;
        private Map<String, Object> inputSchema = new LinkedHashMap<>();
        private Map<String, String> query = new LinkedHashMap<>();
        private Map<String, String> body = new LinkedHashMap<>();
        private Map<String, String> headers = new LinkedHashMap<>();
        private String idempotencyHeader = "Idempotency-Key";
        private String credentialHeader;
        private List<String> allowedTenants = new ArrayList<>();
        private List<String> allowedWorkspaces = new ArrayList<>();
        private List<String> allowedAgents = new ArrayList<>();
        private List<String> allowedUsers = new ArrayList<>();
        private List<String> allowedRoles = new ArrayList<>();
        private long connectTimeoutMs = 3_000;
        private long requestTimeoutMs = 5_000;
        private int maxResponseBytes = 65_536;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public String getMethod() {
            return method;
        }

        public void setMethod(String method) {
            this.method = method;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public Map<String, Object> getInputSchema() {
            return inputSchema;
        }

        public void setInputSchema(Map<String, Object> inputSchema) {
            this.inputSchema = inputSchema == null ? new LinkedHashMap<>() : inputSchema;
        }

        public Map<String, String> getQuery() {
            return query;
        }

        public void setQuery(Map<String, String> query) {
            this.query = query == null ? new LinkedHashMap<>() : query;
        }

        public Map<String, String> getBody() {
            return body;
        }

        public void setBody(Map<String, String> body) {
            this.body = body == null ? new LinkedHashMap<>() : body;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, String> headers) {
            this.headers = headers == null ? new LinkedHashMap<>() : headers;
        }

        public String getIdempotencyHeader() {
            return idempotencyHeader;
        }

        public void setIdempotencyHeader(String idempotencyHeader) {
            this.idempotencyHeader = idempotencyHeader;
        }

        public String getCredentialHeader() {
            return credentialHeader;
        }

        public void setCredentialHeader(String credentialHeader) {
            this.credentialHeader = credentialHeader;
        }

        public List<String> getAllowedTenants() {
            return allowedTenants;
        }

        public void setAllowedTenants(List<String> allowedTenants) {
            this.allowedTenants = allowedTenants == null ? new ArrayList<>() : allowedTenants;
        }

        public List<String> getAllowedWorkspaces() {
            return allowedWorkspaces;
        }

        public void setAllowedWorkspaces(List<String> allowedWorkspaces) {
            this.allowedWorkspaces = allowedWorkspaces == null ? new ArrayList<>() : allowedWorkspaces;
        }

        public List<String> getAllowedAgents() {
            return allowedAgents;
        }

        public void setAllowedAgents(List<String> allowedAgents) {
            this.allowedAgents = allowedAgents == null ? new ArrayList<>() : allowedAgents;
        }

        public List<String> getAllowedUsers() {
            return allowedUsers;
        }

        public void setAllowedUsers(List<String> allowedUsers) {
            this.allowedUsers = allowedUsers == null ? new ArrayList<>() : allowedUsers;
        }

        public List<String> getAllowedRoles() {
            return allowedRoles;
        }

        public void setAllowedRoles(List<String> allowedRoles) {
            this.allowedRoles = allowedRoles == null ? new ArrayList<>() : allowedRoles;
        }

        public long getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(long connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public long getRequestTimeoutMs() {
            return requestTimeoutMs;
        }

        public void setRequestTimeoutMs(long requestTimeoutMs) {
            this.requestTimeoutMs = requestTimeoutMs;
        }

        public int getMaxResponseBytes() {
            return maxResponseBytes;
        }

        public void setMaxResponseBytes(int maxResponseBytes) {
            this.maxResponseBytes = maxResponseBytes;
        }
    }

    /**
     * Source-local OpenAPI JSON document and the explicit subset of GET
     * operations that may be registered as read-only tools. Authentication,
     * headers, timeouts and scopes are supplied here, never derived from the
     * document's security schemes.
     */
    public static class OpenApi {

        private String name;
        private String location;
        private List<String> allowedOperationIds = new ArrayList<>();
        private String baseUrl;
        private Map<String, String> headers = new LinkedHashMap<>();
        private String credentialHeader;
        private List<String> allowedTenants = new ArrayList<>();
        private List<String> allowedWorkspaces = new ArrayList<>();
        private List<String> allowedAgents = new ArrayList<>();
        private List<String> allowedUsers = new ArrayList<>();
        private List<String> allowedRoles = new ArrayList<>();
        private long connectTimeoutMs = 3_000;
        private long requestTimeoutMs = 5_000;
        private int maxResponseBytes = 65_536;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getLocation() {
            return location;
        }

        public void setLocation(String location) {
            this.location = location;
        }

        public List<String> getAllowedOperationIds() {
            return allowedOperationIds;
        }

        public void setAllowedOperationIds(List<String> allowedOperationIds) {
            this.allowedOperationIds = allowedOperationIds == null
                ? new ArrayList<>() : allowedOperationIds;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, String> headers) {
            this.headers = headers == null ? new LinkedHashMap<>() : headers;
        }

        public String getCredentialHeader() {
            return credentialHeader;
        }

        public void setCredentialHeader(String credentialHeader) {
            this.credentialHeader = credentialHeader;
        }

        public List<String> getAllowedTenants() {
            return allowedTenants;
        }

        public void setAllowedTenants(List<String> allowedTenants) {
            this.allowedTenants = allowedTenants == null ? new ArrayList<>() : allowedTenants;
        }

        public List<String> getAllowedWorkspaces() {
            return allowedWorkspaces;
        }

        public void setAllowedWorkspaces(List<String> allowedWorkspaces) {
            this.allowedWorkspaces = allowedWorkspaces == null
                ? new ArrayList<>() : allowedWorkspaces;
        }

        public List<String> getAllowedAgents() {
            return allowedAgents;
        }

        public void setAllowedAgents(List<String> allowedAgents) {
            this.allowedAgents = allowedAgents == null ? new ArrayList<>() : allowedAgents;
        }

        public List<String> getAllowedUsers() {
            return allowedUsers;
        }

        public void setAllowedUsers(List<String> allowedUsers) {
            this.allowedUsers = allowedUsers == null ? new ArrayList<>() : allowedUsers;
        }

        public List<String> getAllowedRoles() {
            return allowedRoles;
        }

        public void setAllowedRoles(List<String> allowedRoles) {
            this.allowedRoles = allowedRoles == null ? new ArrayList<>() : allowedRoles;
        }

        public long getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(long connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public long getRequestTimeoutMs() {
            return requestTimeoutMs;
        }

        public void setRequestTimeoutMs(long requestTimeoutMs) {
            this.requestTimeoutMs = requestTimeoutMs;
        }

        public int getMaxResponseBytes() {
            return maxResponseBytes;
        }

        public void setMaxResponseBytes(int maxResponseBytes) {
            this.maxResponseBytes = maxResponseBytes;
        }
    }

    /**
     * Source-local OpenAPI JSON document and the explicit subset of write
     * operations that may be registered as approval-gated write tools. The
     * location, headers, timeouts and scopes share the read-only import shape;
     * the idempotency header is write-only configuration.
     */
    public static class OpenApiWrite extends OpenApi {

        private String idempotencyHeader = "Idempotency-Key";

        public String getIdempotencyHeader() {
            return idempotencyHeader;
        }

        public void setIdempotencyHeader(String idempotencyHeader) {
            this.idempotencyHeader = idempotencyHeader;
        }
    }
}
