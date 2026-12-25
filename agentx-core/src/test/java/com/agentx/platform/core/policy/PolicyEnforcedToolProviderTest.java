package com.agentx.platform.core.policy;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import com.agentx.platform.core.tool.WriteToolProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolicyEnforcedToolProviderTest {

    private static final RuntimeRequest ANALYST = request(Set.of("analyst"));
    private static final RuntimeRequest UNPRIVILEGED = request(Set.of());

    @Test
    void readOnlyToolsAreFilteredAtListingAndRecheckedBeforeInvocation() {
        AtomicInteger allowedCalls = new AtomicInteger();
        ReadOnlyTool allowed = readTool("allowed_tool", allowedCalls);
        ReadOnlyTool other = readTool("other_tool", new AtomicInteger());
        ReadOnlyToolProvider delegate = request -> List.of(allowed, other);
        ConnectorAccessPolicy policy = access ->
            access.access() == ToolAccessKind.READ
                && access.toolName().equals("allowed_tool")
                && access.roles().contains("analyst")
                ? ConnectorAccessDecision.ALLOW
                : ConnectorAccessDecision.DENY;

        ReadOnlyToolProvider enforced = PolicyEnforcedReadOnlyToolProvider.enforce(
            delegate, policy);

        assertEquals(List.of(), names(enforced.toolsFor(UNPRIVILEGED)));
        List<ReadOnlyTool> visible = enforced.toolsFor(ANALYST);
        assertEquals(List.of("allowed_tool"), names(visible));
        assertEquals("test allowed_tool", visible.get(0).descriptor().description());
        assertEquals(0, allowedCalls.get(), "listing must not invoke the tool");

        ToolResult accepted = visible.get(0).invoke(invocation("allowed_tool", "analyst"));
        assertTrue(accepted.success());
        assertEquals(1, allowedCalls.get());

        ToolResult denied = visible.get(0).invoke(invocation("allowed_tool", ""));
        assertFalse(denied.success());
        assertEquals(ConnectorAccessPolicy.DENIED_MESSAGE, denied.content());
        assertEquals(1, allowedCalls.get(), "an invocation-time denial must not call the delegate");
    }

    @Test
    void writeToolsAreFilteredAtListingAndRecheckedBeforeInvocation() {
        AtomicInteger allowedCalls = new AtomicInteger();
        WriteTool allowed = writeTool("allowed_write", allowedCalls);
        WriteTool other = writeTool("other_write", new AtomicInteger());
        WriteToolProvider delegate = request -> List.of(allowed, other);
        ConnectorAccessPolicy policy = access ->
            access.access() == ToolAccessKind.WRITE
                && access.toolName().equals("allowed_write")
                && access.roles().contains("analyst")
                ? ConnectorAccessDecision.ALLOW
                : ConnectorAccessDecision.DENY;

        WriteToolProvider enforced = PolicyEnforcedWriteToolProvider.enforce(
            delegate, policy);

        assertEquals(List.of(), names(enforced.toolsFor(UNPRIVILEGED)));
        List<WriteTool> visible = enforced.toolsFor(ANALYST);
        assertEquals(List.of("allowed_write"), names(visible));
        assertEquals(0, allowedCalls.get());

        assertTrue(visible.get(0).invoke(invocation("allowed_write", "analyst")).success());
        assertEquals(1, allowedCalls.get());
        ToolResult denied = visible.get(0).invoke(invocation("allowed_write", ""));
        assertFalse(denied.success());
        assertEquals(ConnectorAccessPolicy.DENIED_MESSAGE, denied.content());
        assertEquals(1, allowedCalls.get());
    }

    @Test
    void aNullPolicyLeavesTheAuthorizedProviderBehaviorUnchanged() {
        ReadOnlyTool tool = readTool("only_tool", new AtomicInteger());
        ReadOnlyToolProvider provider = PolicyEnforcedReadOnlyToolProvider.enforce(
            request -> List.of(tool), null);

        assertEquals(List.of("only_tool"), names(provider.toolsFor(UNPRIVILEGED)));
    }

    private static List<String> names(List<?> tools) {
        return tools.stream()
            .map(tool -> tool instanceof ReadOnlyTool read ? read.descriptor().name()
                : ((WriteTool) tool).descriptor().name())
            .toList();
    }

    private static RuntimeRequest request(Set<String> roles) {
        return new RuntimeRequest(
            "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", Map.of(), List.of(), roles);
    }

    private static ToolInvocation invocation(String toolName, String role) {
        return new ToolInvocation(
            "call_1",
            toolName,
            Map.of("x", 1),
            new ToolInvocationContext(
                "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1",
                role.isEmpty() ? Set.of() : Set.of(role))
        );
    }

    private static ReadOnlyTool readTool(String name, AtomicInteger calls) {
        return new ReadOnlyTool() {
            @Override
            public ToolDescriptor descriptor() {
                return new ToolDescriptor(name, "test " + name, Map.of("type", "object"));
            }

            @Override
            public ToolResult invoke(ToolInvocation invocation) {
                calls.incrementAndGet();
                return ToolResult.success("read:" + name);
            }
        };
    }

    private static WriteTool writeTool(String name, AtomicInteger calls) {
        return new WriteTool() {
            @Override
            public ToolDescriptor descriptor() {
                return new ToolDescriptor(name, "test " + name, Map.of("type", "object"));
            }

            @Override
            public ToolResult invoke(ToolInvocation invocation) {
                calls.incrementAndGet();
                return ToolResult.success("write:" + name);
            }
        };
    }
}
