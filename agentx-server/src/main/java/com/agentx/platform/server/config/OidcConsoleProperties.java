package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Optional standard OIDC Authorization Code + PKCE configuration for the
 * console administrator login. Disabled by default; local configured
 * credentials remain available unless {@link #exclusive} is enabled together
 * with OIDC.
 */
@ConfigurationProperties(prefix = "agentx.console.oidc")
public class OidcConsoleProperties {

    private boolean enabled;
    private boolean exclusive;
    private String displayName = "企业 SSO";
    private String issuerUri;
    private String clientId;
    private String clientSecret;
    private String redirectUri;
    private String scopes = "openid profile email";
    private String usernameClaim = "preferred_username";
    private String tenantClaim = "tenant_id";
    private String workspaceClaim = "workspace_id";
    private String rolesClaim = "roles";
    private Map<String, String> roleMappings = new LinkedHashMap<>();
    private long connectTimeoutMs = 3_000;
    private long requestTimeoutMs = 5_000;
    private int maxResponseBytes = 65_536;
    private int stateTtlSeconds = 300;
    private int maxPendingStates = 1_024;
    private int jwksCacheTtlSeconds = 300;
    private int jwksMinRefreshSeconds = 30;
    private int clockSkewSeconds = 60;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isExclusive() {
        return exclusive;
    }

    public void setExclusive(boolean exclusive) {
        this.exclusive = exclusive;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getIssuerUri() {
        return issuerUri;
    }

    public void setIssuerUri(String issuerUri) {
        this.issuerUri = issuerUri;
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

    public String getScopes() {
        return scopes;
    }

    public void setScopes(String scopes) {
        this.scopes = scopes;
    }

    public String getUsernameClaim() {
        return usernameClaim;
    }

    public void setUsernameClaim(String usernameClaim) {
        this.usernameClaim = usernameClaim;
    }

    public String getTenantClaim() {
        return tenantClaim;
    }

    public void setTenantClaim(String tenantClaim) {
        this.tenantClaim = tenantClaim;
    }

    public String getWorkspaceClaim() {
        return workspaceClaim;
    }

    public void setWorkspaceClaim(String workspaceClaim) {
        this.workspaceClaim = workspaceClaim;
    }

    public String getRolesClaim() {
        return rolesClaim;
    }

    public void setRolesClaim(String rolesClaim) {
        this.rolesClaim = rolesClaim;
    }

    public Map<String, String> getRoleMappings() {
        return roleMappings;
    }

    public void setRoleMappings(Map<String, String> roleMappings) {
        this.roleMappings = roleMappings == null ? new LinkedHashMap<>() : roleMappings;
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

    public int getStateTtlSeconds() {
        return stateTtlSeconds;
    }

    public void setStateTtlSeconds(int stateTtlSeconds) {
        this.stateTtlSeconds = stateTtlSeconds;
    }

    public int getMaxPendingStates() {
        return maxPendingStates;
    }

    public void setMaxPendingStates(int maxPendingStates) {
        this.maxPendingStates = maxPendingStates;
    }

    public int getJwksCacheTtlSeconds() {
        return jwksCacheTtlSeconds;
    }

    public void setJwksCacheTtlSeconds(int jwksCacheTtlSeconds) {
        this.jwksCacheTtlSeconds = jwksCacheTtlSeconds;
    }

    public int getJwksMinRefreshSeconds() {
        return jwksMinRefreshSeconds;
    }

    public void setJwksMinRefreshSeconds(int jwksMinRefreshSeconds) {
        this.jwksMinRefreshSeconds = jwksMinRefreshSeconds;
    }

    public int getClockSkewSeconds() {
        return clockSkewSeconds;
    }

    public void setClockSkewSeconds(int clockSkewSeconds) {
        this.clockSkewSeconds = clockSkewSeconds;
    }

    /**
     * Local configured admin credentials are disabled only in explicit
     * OIDC-exclusive mode. Independent approver credentials are unaffected.
     */
    public boolean localAdminLoginEnabled() {
        return !(enabled && exclusive);
    }
}
