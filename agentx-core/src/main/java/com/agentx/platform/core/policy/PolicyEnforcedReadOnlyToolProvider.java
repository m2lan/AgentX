package com.agentx.platform.core.policy;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.RetrievalCitationSource;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;

import java.util.Objects;

/**
 * Applies a {@link ConnectorAccessPolicy} to tools a provider already
 * authorized: once when listing tools for a run and again at invocation time.
 * The invocation-time check uses the role snapshot carried by the
 * server-created {@link com.agentx.platform.core.tool.ToolInvocationContext}.
 */
public final class PolicyEnforcedReadOnlyToolProvider implements ReadOnlyToolProvider {

    private final ReadOnlyToolProvider delegate;
    private final ConnectorAccessPolicy policy;

    public PolicyEnforcedReadOnlyToolProvider(
        ReadOnlyToolProvider delegate,
        ConnectorAccessPolicy policy
    ) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    public static ReadOnlyToolProvider enforce(
        ReadOnlyToolProvider delegate,
        ConnectorAccessPolicy policy
    ) {
        if (policy == null) {
            return Objects.requireNonNull(delegate, "delegate");
        }
        return new PolicyEnforcedReadOnlyToolProvider(delegate, policy);
    }

    @Override
    public java.util.List<ReadOnlyTool> toolsFor(RuntimeRequest request) {
        Objects.requireNonNull(request, "request");
        return delegate.toolsFor(request).stream()
            .filter(tool -> allows(request, tool.descriptor().name()))
            .map(tool -> (ReadOnlyTool) new EnforcedReadOnlyTool(
                tool, tool.descriptor(), policy))
            .toList();
    }

    private boolean allows(RuntimeRequest request, String toolName) {
        return policy.decide(ConnectorToolAccess.from(
            request, toolName, ToolAccessKind.READ)) == ConnectorAccessDecision.ALLOW;
    }

    private static final class EnforcedReadOnlyTool
        implements ReadOnlyTool, RetrievalCitationSource {

        private final ReadOnlyTool delegate;
        private final ToolDescriptor descriptor;
        private final ConnectorAccessPolicy policy;

        private EnforcedReadOnlyTool(
            ReadOnlyTool delegate,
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
                ToolAccessKind.READ
            ));
            if (decision != ConnectorAccessDecision.ALLOW) {
                return ToolResult.failure(ConnectorAccessPolicy.DENIED_MESSAGE);
            }
            return delegate.invoke(invocation);
        }

        @Override
        public java.util.List<RetrievalCitation> drainCitations(String toolCallId) {
            return delegate instanceof RetrievalCitationSource source
                ? source.drainCitations(toolCallId) : null;
        }
    }
}
