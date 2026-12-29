package com.agentx.platform.server.web;

import com.agentx.platform.core.console.AdminAuditActions;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.policy.ConnectorAccessPolicyDefinition;
import com.agentx.platform.core.policy.ConnectorAccessPolicyService;
import com.agentx.platform.core.policy.ConnectorAccessPolicyState;
import com.agentx.platform.core.policy.ConnectorAccessPolicyVersion;
import com.agentx.platform.core.policy.ConnectorToolAccess;
import com.agentx.platform.core.policy.ToolAccessKind;
import com.agentx.platform.protocol.ConnectorAccessPolicyConsoleSimulationRequest;
import com.agentx.platform.protocol.ConnectorAccessPolicyDraftRequest;
import com.agentx.platform.protocol.ConnectorAccessPolicyPublishRequest;
import com.agentx.platform.protocol.ConnectorAccessPolicyRollbackRequest;
import com.agentx.platform.protocol.ConnectorAccessPolicySimulationView;
import com.agentx.platform.protocol.ConnectorAccessPolicyVersionView;
import com.agentx.platform.protocol.ConsoleConnectorAccessPolicyView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Console routes for versioned connector-access policy. Write operations are
 * limited to platform_admin, audited, and use revision/current-version
 * conditions so concurrent changes return 409 instead of overwriting.
 */
@RestController
@RequestMapping("/console/api/connector-access-policy")
public class ConsoleConnectorAccessPolicyController {

    private final ConsoleSessionService sessions;
    private final ConnectorAccessPolicyService policies;
    private final AdminAuditService audit;

    public ConsoleConnectorAccessPolicyController(
        ConsoleSessionService sessions,
        ConnectorAccessPolicyService policies,
        AdminAuditService audit
    ) {
        this.sessions = sessions;
        this.policies = policies;
        this.audit = audit;
    }

    @GetMapping
    public ConsoleConnectorAccessPolicyView get(HttpServletRequest httpRequest) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        return current(session);
    }

    @PutMapping("/draft")
    public ConsoleConnectorAccessPolicyView saveDraft(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody(required = false) ConnectorAccessPolicyDraftRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requirePolicyWrite(httpRequest, csrf, true);
        if (request == null || request.revision() == null) {
            throw PlatformException.invalid("revision is required");
        }
        if (request.revision() < 0) {
            throw PlatformException.invalid("revision must not be negative");
        }
        ConnectorAccessPolicyDefinition definition =
            ConnectorAccessPolicyViews.definition(new com.agentx.platform.protocol.ConnectorAccessPolicyView(
                request.defaultEffect(), request.rules()));
        policies.updateDraft(
            session.tenantId(), session.workspaceId(), request.revision(),
            definition, session.username());
        recordAudit(session, "draft");
        return current(session);
    }

    @PostMapping("/publish")
    public ConsoleConnectorAccessPolicyView publish(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody(required = false) ConnectorAccessPolicyPublishRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requirePolicyWrite(httpRequest, csrf, true);
        if (request == null || request.revision() == null) {
            throw PlatformException.invalid("revision is required");
        }
        policies.publish(
            session.tenantId(), session.workspaceId(), request.revision(), session.username());
        recordAudit(session, "publish");
        return current(session);
    }

    @PostMapping("/versions/{version}/rollback")
    public ConsoleConnectorAccessPolicyView rollback(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @PathVariable long version,
        @RequestBody(required = false) ConnectorAccessPolicyRollbackRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requirePolicyWrite(httpRequest, csrf, true);
        policies.rollback(
            session.tenantId(), session.workspaceId(), version,
            request == null ? null : request.expectedPublishedVersion(),
            session.username());
        recordAudit(session, "rollback:" + version);
        return current(session);
    }

    @PostMapping("/simulate")
    public ConnectorAccessPolicySimulationView simulate(
        @RequestBody(required = false) ConnectorAccessPolicyConsoleSimulationRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        if (request == null) {
            throw PlatformException.invalid("simulation request is required");
        }
        ConnectorAccessPolicyDefinition candidate;
        if (request.candidate() != null) {
            candidate = ConnectorAccessPolicyViews.definition(request.candidate());
        } else if (request.version() != null) {
            candidate = policies.requireVersion(
                session.tenantId(), session.workspaceId(), request.version()).definition();
        } else {
            candidate = policies.state(session.tenantId(), session.workspaceId())
                .map(ConnectorAccessPolicyState::draft)
                .orElse(ConnectorAccessPolicyDefinition.allowAll());
        }
        ToolAccessKind access = simulationAccess(request.access());
        String tool = required("toolName", request.toolName());
        String agent = required("agentId", request.agentId());
        String user = required("externalUserId", request.externalUserId());
        Set<String> roles = new LinkedHashSet<>();
        if (request.roles() != null) {
            for (String role : request.roles()) {
                if (role != null && !role.isBlank() && role.length() <= 128) {
                    roles.add(role.trim());
                }
            }
        }
        ConnectorToolAccess candidateAccess = new ConnectorToolAccess(
            tool, access, session.tenantId(), session.workspaceId(), agent, user,
            roles, "policy-simulation", "policy-simulation");
        return new ConnectorAccessPolicySimulationView(
            policies.simulate(candidate, candidateAccess));
    }

    private ConsoleConnectorAccessPolicyView current(AdminSession session) {
        var state = policies.state(session.tenantId(), session.workspaceId());
        List<ConnectorAccessPolicyVersion> versions =
            policies.versions(session.tenantId(), session.workspaceId());
        ConnectorAccessPolicyVersionView published = null;
        if (state.isPresent() && state.get().publishedVersion() != null) {
            long target = state.get().publishedVersion();
            published = versions.stream()
                .filter(version -> version.version() == target)
                .findFirst()
                .map(ConnectorAccessPolicyViews::version)
                .orElse(null);
        }
        return new ConsoleConnectorAccessPolicyView(
            state.map(ConnectorAccessPolicyViews::state).orElse(null),
            published,
            versions.stream().map(ConnectorAccessPolicyViews::version).toList());
    }

    private static ToolAccessKind simulationAccess(String raw) {
        if (raw == null) {
            throw PlatformException.invalid("access must be read or write");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "read" -> ToolAccessKind.READ;
            case "write" -> ToolAccessKind.WRITE;
            default -> throw PlatformException.invalid("access must be read or write");
        };
    }

    private static String required(String field, String value) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw PlatformException.invalid(
                field + " must be between 1 and 128 non-blank characters");
        }
        return value.trim();
    }

    private void recordAudit(AdminSession session, String suffix) {
        audit.record(
            session.username(), session.tenantId(), session.workspaceId(), session.roles(),
            AdminAuditActions.POLICY_CHANGE, "connector_access_policy",
            suffix, "success");
    }
}
