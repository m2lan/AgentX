package com.agentx.platform.server.config;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
}
