package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Explicit allowlisted MCP server configuration. A server is contacted once at
 * startup for handshake and tool discovery; only the explicitly allowed tool
 * names become platform tools, and only names in {@code readOnlyTools} are
 * registered as read-only. All other allowed tools remain approval-gated write
 * tools regardless of any server-supplied annotation.
 */
@ConfigurationProperties(prefix = "agentx.connectors.mcp")
public class McpConnectorProperties {

    private boolean enabled;
    private List<Server> servers = new ArrayList<>();
    private Refresh refresh = new Refresh();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<Server> getServers() {
        return servers;
    }

    public void setServers(List<Server> servers) {
        this.servers = servers == null ? new ArrayList<>() : servers;
    }

    public Refresh getRefresh() {
        return refresh;
    }

    public void setRefresh(Refresh refresh) {
        this.refresh = refresh == null ? new Refresh() : refresh;
    }

    public static class Refresh {

        private boolean enabled;
        private long intervalMs = 60_000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getIntervalMs() {
            return intervalMs;
        }

        public void setIntervalMs(long intervalMs) {
            this.intervalMs = intervalMs;
        }
    }

    public static class Server {

        private String name;
        private String url;
        private Map<String, String> headers = new LinkedHashMap<>();
        private String credentialHeader;
        private List<String> allowedTools = new ArrayList<>();
        private List<String> readOnlyTools = new ArrayList<>();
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

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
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

        public List<String> getAllowedTools() {
            return allowedTools;
        }

        public void setAllowedTools(List<String> allowedTools) {
            this.allowedTools = allowedTools == null ? new ArrayList<>() : allowedTools;
        }

        public List<String> getReadOnlyTools() {
            return readOnlyTools;
        }

        public void setReadOnlyTools(List<String> readOnlyTools) {
            this.readOnlyTools = readOnlyTools == null ? new ArrayList<>() : readOnlyTools;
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
}
