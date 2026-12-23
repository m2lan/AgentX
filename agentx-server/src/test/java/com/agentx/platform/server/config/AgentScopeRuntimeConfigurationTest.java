package com.agentx.platform.server.config;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentScopeRuntimeConfigurationTest {

    private final AgentScopeRuntimeConfiguration configuration = new AgentScopeRuntimeConfiguration();

    @Test
    void missingProviderKeyFailsBeforeTheServerStarts() {
        assertThrows(IllegalStateException.class, () -> configuration.createRuntime(
            ReadOnlyToolProvider.none(), "  ", "qwen-plus", "", "prompt", 2, 1));
    }

    @Test
    void configuredProviderCreatesAnAgentScopeRuntimeWithoutCallingTheNetwork() {
        AgentRuntime runtime = configuration.createRuntime(
            ReadOnlyToolProvider.none(),
            "test-not-a-real-provider-key", "qwen-plus", "", "prompt", 2, 1);

        assertInstanceOf(AgentScopeRuntime.class, runtime);
    }

    @Test
    void combinesMultipleHostProvidersInsteadOfSilentlyPickingOne() {
        ReadOnlyTool first = tool("first_tool");
        ReadOnlyTool second = tool("second_tool");
        ReadOnlyToolProvider combined = AgentScopeRuntimeConfiguration.combineTools(List.of(
            request -> List.of(first),
            request -> List.of(second)
        ));
        RuntimeRequest request = new RuntimeRequest(
            "run_combine", "sess_combine", "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", Map.of());

        assertEquals(List.of("first_tool", "second_tool"), combined.toolsFor(request).stream()
            .map(tool -> tool.descriptor().name())
            .toList());
        assertEquals(0, AgentScopeRuntimeConfiguration.combineTools(List.of())
            .toolsFor(request).size());
    }

    private static ReadOnlyTool tool(String name) {
        return new ReadOnlyTool() {
            @Override
            public ToolDescriptor descriptor() {
                return new ToolDescriptor(name, "test tool", Map.of("type", "object"));
            }

            @Override
            public ToolResult invoke(com.agentx.platform.core.tool.ToolInvocation invocation) {
                return ToolResult.success("ok");
            }
        };
    }
}
