package com.agentx.platform.server.config;

import com.agentx.platform.server.oauth.OAuthClientConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OAuth 2.0 client-credentials identities for connectors. Disabled by default;
 * these clients are shared connector identities and do not replace the
 * per-user {@code DelegatedCredentialProvider} path.
 */
@ConfigurationProperties(prefix = "agentx.oauth")
public class OAuthClientsProperties {

    private boolean enabled;
    private List<Client> clients = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<Client> getClients() {
        return clients;
    }

    public void setClients(List<Client> clients) {
        this.clients = clients == null ? new ArrayList<>() : clients;
    }

    /**
     * Converts bound configuration into immutable validated clients. Duplicate
     * client names or a tool claimed by more than one client fail startup so
     * token selection is never ambiguous.
     */
    public List<OAuthClientConfig> toClients() {
        if (clients == null || clients.isEmpty()) {
            throw new IllegalArgumentException(
                "agentx.oauth.enabled=true requires at least one client in agentx.oauth.clients");
        }
        List<OAuthClientConfig> converted = new ArrayList<>(clients.size());
        Set<String> names = new HashSet<>();
        Map<String, String> toolOwners = new LinkedHashMap<>();
        for (int index = 0; index < clients.size(); index++) {
            Client client = clients.get(index);
            String field = "Invalid agentx.oauth.clients[" + index + "]";
            if (client == null) {
                throw new IllegalArgumentException(field + ": entry must not be null");
            }
            OAuthClientConfig config;
            try {
                config = new OAuthClientConfig(
                    client.getName(),
                    client.getTokenUri(),
                    client.getRevocationUri(),
                    client.getClientId(),
                    client.getClientSecret(),
                    client.getScopes(),
                    client.getAllowedTools(),
                    client.getExpirySkewSeconds(),
                    client.getRequestTimeoutMs()
                );
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                    field + ": " + exception.getMessage(), exception);
            }
            if (!names.add(config.name())) {
                throw new IllegalArgumentException(field + ": duplicate client name");
            }
            for (String tool : config.allowedTools()) {
                String existing = toolOwners.putIfAbsent(tool, config.name());
                if (existing != null) {
                    throw new IllegalArgumentException(
                        field + ": tool '" + tool + "' is already assigned to another client");
                }
            }
            converted.add(config);
        }
        return List.copyOf(converted);
    }

    public static class Client {

        private String name;
        private String tokenUri;
        private String revocationUri;
        private String clientId;
        private String clientSecret;
        private List<String> scopes = new ArrayList<>();
        private List<String> allowedTools = new ArrayList<>();
        private long expirySkewSeconds = 30;
        private long requestTimeoutMs = 5_000;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getTokenUri() {
            return tokenUri;
        }

        public void setTokenUri(String tokenUri) {
            this.tokenUri = tokenUri;
        }

        public String getRevocationUri() {
            return revocationUri;
        }

        public void setRevocationUri(String revocationUri) {
            this.revocationUri = revocationUri;
        }

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getClientSecret() {
            return clientSecret;
        }

        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
        }

        public List<String> getScopes() {
            return scopes;
        }

        public void setScopes(List<String> scopes) {
            this.scopes = scopes == null ? new ArrayList<>() : scopes;
        }

        public List<String> getAllowedTools() {
            return allowedTools;
        }

        public void setAllowedTools(List<String> allowedTools) {
            this.allowedTools = allowedTools == null ? new ArrayList<>() : allowedTools;
        }

        public long getExpirySkewSeconds() {
            return expirySkewSeconds;
        }

        public void setExpirySkewSeconds(long expirySkewSeconds) {
            this.expirySkewSeconds = expirySkewSeconds;
        }

        public long getRequestTimeoutMs() {
            return requestTimeoutMs;
        }

        public void setRequestTimeoutMs(long requestTimeoutMs) {
            this.requestTimeoutMs = requestTimeoutMs;
        }
    }
}
