package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Embed-token signing configuration. Only the active key issues tokens; the
 * previous keys are verification-only so a rotation can overlap with the
 * maximum token lifetime (one hour).
 */
@ConfigurationProperties(prefix = "agentx.security")
public class SecurityProperties {

    private String signingSecret;
    private String signingKeyId = "k1";
    private List<VerificationKey> verificationKeys = new ArrayList<>();
    private List<String> allowedRoles = new ArrayList<>();

    public String getSigningSecret() {
        return signingSecret;
    }

    public void setSigningSecret(String signingSecret) {
        this.signingSecret = signingSecret;
    }

    public String getSigningKeyId() {
        return signingKeyId;
    }

    public void setSigningKeyId(String signingKeyId) {
        this.signingKeyId = signingKeyId;
    }

    public List<VerificationKey> getVerificationKeys() {
        return verificationKeys;
    }

    public void setVerificationKeys(List<VerificationKey> verificationKeys) {
        this.verificationKeys = verificationKeys == null ? new ArrayList<>() : verificationKeys;
    }

    public List<String> getAllowedRoles() {
        return allowedRoles;
    }

    public void setAllowedRoles(List<String> allowedRoles) {
        this.allowedRoles = allowedRoles == null ? new ArrayList<>() : allowedRoles;
    }

    public static class VerificationKey {

        private String id;
        private String secret;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        @Override
        public String toString() {
            return "VerificationKey[id=" + id + "]";
        }
    }
}
