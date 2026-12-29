package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.policy.ConnectorAccessDecision;
import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.policy.ConnectorAccessRule;
import com.agentx.platform.core.policy.ConnectorToolAccess;
import com.agentx.platform.core.policy.LayeredConnectorAccessPolicy;
import com.agentx.platform.core.policy.RuleBasedConnectorAccessPolicy;
import com.agentx.platform.core.policy.ToolAccessKind;
import com.agentx.platform.protocol.ConnectorAccessPolicySimulationRequest;
import com.agentx.platform.protocol.ConnectorAccessPolicySimulationView;
import com.agentx.platform.protocol.ConnectorAccessPolicyView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Admin-key-only, read-only visibility and simulation for the startup-time
 * connector access rules. Neither endpoint evaluates connector allowlists,
 * token scope, approval or upstream authorization and neither changes the
 * policy used for real tool calls.
 */
@RestController
@RequestMapping("/v1/connectors/access-policy")
public class ConnectorAccessPolicyAdminController {

    private final AdminKeyVerifier adminKeys;
    private final ConnectorAccessPolicy policy;

    public ConnectorAccessPolicyAdminController(
        AdminKeyVerifier adminKeys,
        ConnectorAccessPolicy policy
    ) {
        this.adminKeys = adminKeys;
        this.policy = policy;
    }

    @GetMapping
    public ConnectorAccessPolicyView snapshot(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        ConnectorAccessPolicy snapshotPolicy = policy instanceof LayeredConnectorAccessPolicy layered
            ? layered.baseline()
            : policy;
        if (!(snapshotPolicy instanceof RuleBasedConnectorAccessPolicy rules)) {
            throw PlatformException.internal("Connector access policy is not introspectable", null);
        }
        List<ConnectorAccessPolicyView.RuleView> views = new ArrayList<>(rules.rules().size());
        for (ConnectorAccessRule rule : rules.rules()) {
            views.add(new ConnectorAccessPolicyView.RuleView(
                rule.toolName(),
                rule.access() == null
                    ? "any"
                    : rule.access().name().toLowerCase(Locale.ROOT),
                rule.effect().name().toLowerCase(Locale.ROOT),
                sorted(rule.tenants()),
                sorted(rule.workspaces()),
                sorted(rule.agents()),
                sorted(rule.users()),
                sorted(rule.roles())
            ));
        }
        return new ConnectorAccessPolicyView(
            rules.defaultDecision().name().toLowerCase(Locale.ROOT), views);
    }

    @PostMapping("/simulate")
    public ConnectorAccessPolicySimulationView simulate(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
        @RequestBody ConnectorAccessPolicySimulationRequest request
    ) {
        adminKeys.requireValid(adminKey);
        if (request == null) {
            throw PlatformException.invalid("simulation request is required");
        }
        ConnectorToolAccess candidate = new ConnectorToolAccess(
            required("toolName", request.toolName(), 128),
            access(request.access()),
            required("tenantId", request.tenantId(), 128),
            required("workspaceId", request.workspaceId(), 128),
            required("agentId", request.agentId(), 128),
            required("externalUserId", request.externalUserId(), 128),
            roles(request.roles()),
            "policy-simulation",
            "policy-simulation"
        );
        ConnectorAccessDecision decision = policy.decide(candidate);
        return new ConnectorAccessPolicySimulationView(
            decision == ConnectorAccessDecision.ALLOW);
    }

    private static ToolAccessKind access(String raw) {
        if (raw == null) {
            throw PlatformException.invalid("access must be read or write");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "read" -> ToolAccessKind.READ;
            case "write" -> ToolAccessKind.WRITE;
            default -> throw PlatformException.invalid("access must be read or write");
        };
    }

    private static Set<String> roles(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> roles = new LinkedHashSet<>();
        for (String role : raw) {
            if (role == null || role.isBlank() || role.length() > 128) {
                throw PlatformException.invalid("roles must contain 1-128 non-blank characters");
            }
            roles.add(role);
        }
        return Set.copyOf(roles);
    }

    private static String required(String field, String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw PlatformException.invalid(
                field + " must be 1-" + maxLength + " non-blank characters");
        }
        return value;
    }

    private static List<String> sorted(Set<String> values) {
        return values.stream().sorted().toList();
    }
}
