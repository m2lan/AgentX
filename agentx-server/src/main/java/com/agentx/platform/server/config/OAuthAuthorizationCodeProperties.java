package com.agentx.platform.server.config;

import com.agentx.platform.server.oauth.OAuthAuthorizationCodeProviderConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Per-user OAuth 2.0 authorization-code providers. Disabled by default; a
 * server-side token encryption key is required when enabled. This is separate
 * from the shared client-credentials clients under agentx.oauth.clients.
 */
@ConfigurationProperties(prefix = "agentx.oauth.authorization-code")
public class OAuthAuthorizationCodeProperties {

    private boolean enabled;
    private String encryptionKey;
    private List<Provider> providers = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEncryptionKey() {
        return encryptionKey;
    }

    public void setEncryptionKey(String encryptionKey) {
        this.encryptionKey = encryptionKey;
    }

    public List<Provider> getProviders() {
        return providers;
    }

    public void setProviders(List<Provider> providers) {
        this.providers = providers == null ? new ArrayList<>() : providers;
    }

    public List<OAuthAuthorizationCodeProviderConfig> toProviders() {
        if (providers == null || providers.isEmpty()) {
            throw new IllegalArgumentException(
                "agentx.oauth.authorization-code.enabled=true requires at least one provider");
        }
        List<OAuthAuthorizationCodeProviderConfig> converted = new ArrayList<>(providers.size());
        Set<String> names = new HashSet<>();
        Map<String, String> toolOwners = new LinkedHashMap<>();
        for (int index = 0; index < providers.size(); index++) {
            Provider provider = providers.get(index);
            String field = "Invalid agentx.oauth.authorization-code.providers[" + index + "]";
            if (provider == null) {
                throw new IllegalArgumentException(field + ": entry must not be null");
            }
            OAuthAuthorizationCodeProviderConfig config;
            try {
                config = new OAuthAuthorizationCodeProviderConfig(
                    provider.getName(),
                    provider.getAuthorizationUri(),
                    provider.getTokenUri(),
                    provider.getRevocationUri(),
                    provider.getClientId(),
                    provider.getClientSecret(),
                    provider.getRedirectUri(),
                    provider.getScopes(),
                    provider.getAllowedTools(),
                    provider.getExpirySkewSeconds(),
                    provider.getRequestTimeoutMs()
                );
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                    field + ": " + exception.getMessage(), exception);
            }
            if (!names.add(config.name())) {
                throw new IllegalArgumentException(field + ": duplicate provider name");
            }
            for (String tool : config.allowedTools()) {
                String existing = toolOwners.putIfAbsent(tool, config.name());
                if (existing != null) {
                    throw new IllegalArgumentException(
                        field + ": tool '" + tool + "' is already assigned to another provider");
                }
            }
            converted.add(config);
        }
        return List.copyOf(converted);
    }

    public static class Provider {

        private String name;
        private String authorizationUri;
        private String tokenUri;
        private String revocationUri;
        private String clientId;
        private String clientSecret;
        private String redirectUri;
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

        public String getAuthorizationUri() {
            return authorizationUri;
        }

        public void setAuthorizationUri(String authorizationUri) {
            this.authorizationUri = authorizationUri;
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

        public String getRedirectUri() {
            return redirectUri;
        }

        public void setRedirectUri(String redirectUri) {
            this.redirectUri = redirectUri;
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
