package com.agentx.platform.server.config;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import com.agentx.platform.server.AgentxPlatformApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

    @Test
    void springWiringConnectsTheApprovalGateAndStartsWithoutCallingTheModel() {
        String signingSecret = String.join(
            "-", "agentscope-wiring", "test", "signing", "secret", "0123456789", "abcdef");
        String adminKey = String.join(
            "-", "agentscope-wiring", "test", "admin", "key", "0123456789", "abcdef");
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(
            AgentxPlatformApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--agentx.runtime=agentscope",
                "--agentx.agentscope.api-key=test-not-a-real-provider-key",
                "--agentx.worker.enabled=false",
                "--agentx.security.signing-secret=" + signingSecret,
                "--agentx.security.admin-key=" + adminKey,
                "--spring.datasource.url=jdbc:h2:mem:agentscope_wiring;MODE=PostgreSQL;"
                    + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa",
                "--spring.datasource.password="
            )) {
            assertInstanceOf(AgentScopeRuntime.class, context.getBean(AgentRuntime.class));
            ToolApprovalGate gate = context.getBean(ToolApprovalGate.class);
            assertNotNull(gate);
            assertEquals(ToolApprovalService.class, gate.getClass());
        }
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
