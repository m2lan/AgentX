package com.agentx.platform.core.policy;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import com.agentx.platform.core.tool.WriteToolProvider;

import java.util.List;
import java.util.Objects;

/**
 * Write-tool counterpart of {@link PolicyEnforcedReadOnlyToolProvider}. It
 * narrows the already authorized write tools and rechecks the policy right
 * before delegation; approval gating remains outside and is never bypassed.
 */
public final class PolicyEnforcedWriteToolProvider implements WriteToolProvider {

    private final WriteToolProvider delegate;
    private final ConnectorAccessPolicy policy;

    public PolicyEnforcedWriteToolProvider(
        WriteToolProvider delegate,
        ConnectorAccessPolicy policy
    ) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    public static WriteToolProvider enforce(
        WriteToolProvider delegate,
        ConnectorAccessPolicy policy
    ) {
        if (policy == null) {
            return Objects.requireNonNull(delegate, "delegate");
        }
        return new PolicyEnforcedWriteToolProvider(delegate, policy);
    }

    @Override
    public List<WriteTool> toolsFor(RuntimeRequest request) {
        Objects.requireNonNull(request, "request");
        return delegate.toolsFor(request).stream()
            .filter(tool -> allows(request, tool.descriptor().name()))
            .map(tool -> (WriteTool) new EnforcedWriteTool(
                tool, tool.descriptor(), policy))
            .toList();
    }

    private boolean allows(RuntimeRequest request, String toolName) {
        return policy.decide(ConnectorToolAccess.from(
            request, toolName, ToolAccessKind.WRITE)) == ConnectorAccessDecision.ALLOW;
    }

    private static final class EnforcedWriteTool implements WriteTool {

        private final WriteTool delegate;
        private final ToolDescriptor descriptor;
        private final ConnectorAccessPolicy policy;

        private EnforcedWriteTool(
            WriteTool delegate,
            ToolDescriptor descriptor,
            ConnectorAccessPolicy policy
        ) {
            this.delegate = delegate;
            this.descriptor = descriptor;
            this.policy = policy;
        }

        @Override
        public ToolDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public ToolResult invoke(ToolInvocation invocation) {
            Objects.requireNonNull(invocation, "invocation");
            ConnectorAccessDecision decision = policy.decide(ConnectorToolAccess.from(
                Objects.requireNonNull(invocation.context(), "tool invocation context"),
                descriptor.name(),
                ToolAccessKind.WRITE
            ));
            if (decision != ConnectorAccessDecision.ALLOW) {
                return ToolResult.failure(ConnectorAccessPolicy.DENIED_MESSAGE);
            }
            return delegate.invoke(invocation);
        }
    }
}
