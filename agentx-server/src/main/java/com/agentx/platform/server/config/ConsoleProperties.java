package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Pilot administrator console configuration. The console and all of its
 * session routes are disabled by default. Passwords come only from deployment
 * configuration/environment, never from source or the browser bundle.
 */
@ConfigurationProperties(prefix = "agentx.console")
public class ConsoleProperties {

    private boolean enabled;
    private String staticDir = "agentx-console/dist";
    private PilotAdmin admin = new PilotAdmin();
    private List<PilotAdmin> admins = new ArrayList<>();
    private List<PilotApprover> approvers = new ArrayList<>();
    private int sessionTtlMinutes = 30;
    private int debugTokenTtlSeconds = 900;
    private int approverTokenTtlSeconds = 900;
    private boolean cookieSecure;
    private Acceptance acceptance = new Acceptance();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getStaticDir() {
        return staticDir;
    }

    public void setStaticDir(String staticDir) {
        this.staticDir = staticDir;
    }

    public PilotAdmin getAdmin() {
        return admin;
    }

    public void setAdmin(PilotAdmin admin) {
        this.admin = admin == null ? new PilotAdmin() : admin;
    }

    public List<PilotAdmin> getAdmins() {
        return admins;
    }

    public void setAdmins(List<PilotAdmin> admins) {
        this.admins = admins == null ? new ArrayList<>() : admins;
    }

    public List<PilotApprover> getApprovers() {
        return approvers;
    }

    public void setApprovers(List<PilotApprover> approvers) {
        this.approvers = approvers == null ? new ArrayList<>() : approvers;
    }

    public int getSessionTtlMinutes() {
        return sessionTtlMinutes;
    }

    public void setSessionTtlMinutes(int sessionTtlMinutes) {
        this.sessionTtlMinutes = sessionTtlMinutes;
    }

    public int getDebugTokenTtlSeconds() {
        return debugTokenTtlSeconds;
    }

    public void setDebugTokenTtlSeconds(int debugTokenTtlSeconds) {
        this.debugTokenTtlSeconds = debugTokenTtlSeconds;
    }

    public int getApproverTokenTtlSeconds() {
        return approverTokenTtlSeconds;
    }

    public void setApproverTokenTtlSeconds(int approverTokenTtlSeconds) {
        this.approverTokenTtlSeconds = approverTokenTtlSeconds;
    }

    public boolean isCookieSecure() {
        return cookieSecure;
    }

    public void setCookieSecure(boolean cookieSecure) {
        this.cookieSecure = cookieSecure;
    }

    public Acceptance getAcceptance() {
        return acceptance;
    }

    public void setAcceptance(Acceptance acceptance) {
        this.acceptance = acceptance == null ? new Acceptance() : acceptance;
    }

    /**
     * Off-by-default test helper configuration; only the local browser
     * acceptance script enables it.
     */
    public static class Acceptance {
        private boolean enabled;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class PilotAdmin {

        private String username = "pilot-admin";
        private String password = "";
        private String tenantId = "tenant-local";
        private String workspaceId = "workspace-local";
        private List<String> roles = new ArrayList<>();

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getWorkspaceId() {
            return workspaceId;
        }

        public void setWorkspaceId(String workspaceId) {
            this.workspaceId = workspaceId;
        }

        public List<String> getRoles() {
            return roles;
        }

        public void setRoles(List<String> roles) {
            this.roles = roles == null ? new ArrayList<>() : roles;
        }

        @Override
        public String toString() {
            return "PilotAdmin[username=" + username + ", tenantId=" + tenantId
                + ", workspaceId=" + workspaceId + "]";
        }
    }

    /**
     * Independent pilot approver identity. Platform administrators never
     * inherit these credentials or the approver role.
     */
    public static class PilotApprover {

        private String username = "";
        private String password = "";
        private String tenantId = "";
        private String workspaceId = "";
        private String agentId = "";
        private String externalUserId = "";

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getWorkspaceId() {
            return workspaceId;
        }

        public void setWorkspaceId(String workspaceId) {
            this.workspaceId = workspaceId;
        }

        public String getAgentId() {
            return agentId;
        }

        public void setAgentId(String agentId) {
            this.agentId = agentId;
        }

        public String getExternalUserId() {
            return externalUserId;
        }

        public void setExternalUserId(String externalUserId) {
            this.externalUserId = externalUserId;
        }

        @Override
        public String toString() {
            return "PilotApprover[username=" + username + ", tenantId=" + tenantId
                + ", workspaceId=" + workspaceId + ", agentId=" + agentId + "]";
        }
    }
}
