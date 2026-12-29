package com.agentx.platform.server.config;

import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.runtime.AgentRunConfiguration;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.model.ContractEmbeddingClient;
import com.agentx.platform.knowledge.search.KnowledgeHybridSearcher;
import com.agentx.platform.knowledge.search.KnowledgeSearchToolProvider;
import com.agentx.platform.knowledge.search.KnowledgeTokenizer;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import com.agentx.platform.runtime.agentscope.ModelRegistry;
import com.agentx.platform.runtime.agentscope.OpenAiCompatibleChatModel;
import com.agentx.platform.server.AgentxPlatformApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void validatesEveryDeclaredModelRefAndRejectsKeysAndRegistryMismatches() {
        AgentModelsProperties properties = new AgentModelsProperties();
        properties.setModelRefs(List.of("default", "fast"));
        Map<String, AgentModelsProperties.ModelConfig> models = new LinkedHashMap<>();
        models.put("default", modelConfig("qwen-plus", "synthetic-default-key", null));
        AgentModelsProperties.ModelConfig fast =
            modelConfig("qwen-turbo", null, "AGENTX_TEST_FAST_KEY");
        fast.setMaxIters(2);
        fast.setMaxRetries(3);
        models.put("fast", fast);
        properties.setModels(models);
        System.setProperty("AGENTX_TEST_FAST_KEY", "synthetic-fast-key");
        try {
            ModelRegistry registry = AgentScopeRuntimeConfiguration.buildModelRegistry(
                properties, new StandardEnvironment(),
                "", "qwen-plus", "", 4, 1);
            assertEquals(List.of("default", "fast"), List.copyOf(registry.refs()));
            assertEquals("qwen-plus", registry.require("default").model().getModelName());
            assertEquals("qwen-turbo", registry.require("fast").model().getModelName());
            assertEquals(2, registry.require("fast").maxIters());
            assertEquals(3, registry.require("fast").maxRetries());
        } finally {
            System.clearProperty("AGENTX_TEST_FAST_KEY");
        }

        models.get("fast").setApiKeyEnv("AGENTX_TEST_MISSING_KEY");
        IllegalStateException missingKey = assertThrows(IllegalStateException.class,
            () -> AgentScopeRuntimeConfiguration.buildModelRegistry(
                properties, new StandardEnvironment(),
                "", "qwen-plus", "", 4, 1));
        assertTrue(missingKey.getMessage().contains("Missing API key"));

        properties.getModels().remove("fast");
        IllegalStateException missingRef = assertThrows(IllegalStateException.class,
            () -> AgentScopeRuntimeConfiguration.buildModelRegistry(
                properties, new StandardEnvironment(),
                "", "qwen-plus", "", 4, 1));
        assertTrue(missingRef.getMessage().contains("missing from the configured model registry"),
            missingRef.getMessage());

        properties.setModelRefs(List.of("default"));
        properties.getModels().put(
            "fast", modelConfig("qwen-turbo", "synthetic-fast-key", null));
        IllegalStateException extraRef = assertThrows(IllegalStateException.class,
            () -> AgentScopeRuntimeConfiguration.buildModelRegistry(
                properties, new StandardEnvironment(),
                "", "qwen-plus", "", 4, 1));
        assertTrue(extraRef.getMessage().contains("not declared in agentx.agents.model-refs"));
    }

    @Test
    void legacyDefaultConfigurationRemainsTheSingleDefaultModel() {
        AgentModelsProperties properties = new AgentModelsProperties();
        ModelRegistry registry = AgentScopeRuntimeConfiguration.buildModelRegistry(
            properties, new StandardEnvironment(),
            "synthetic-legacy-key", "qwen-plus", "", 5, 2);

        assertEquals(List.of("default"), List.copyOf(registry.refs()));
        assertEquals("qwen-plus", registry.require(null).model().getModelName());
        assertEquals(5, registry.require("default").maxIters());
        assertEquals(2, registry.require("default").maxRetries());
    }

    @Test
    void openAiCompatibleAndDashScopeProvidersCanBeRegisteredTogether() {
        AgentModelsProperties properties = new AgentModelsProperties();
        properties.setModelRefs(List.of("default", "gateway"));
        Map<String, AgentModelsProperties.ModelConfig> models = new LinkedHashMap<>();
        models.put("default", modelConfig("qwen-plus", "synthetic-dashscope-key", null));
        AgentModelsProperties.ModelConfig gateway =
            modelConfig("gateway-model", "synthetic-gateway-key", null);
        gateway.setProvider("openai-compatible");
        gateway.setBaseUrl("http://127.0.0.1:9/v1");
        gateway.setMaxIters(3);
        gateway.setMaxRetries(2);
        models.put("gateway", gateway);
        properties.setModels(models);

        ModelRegistry registry = AgentScopeRuntimeConfiguration.buildModelRegistry(
            properties, new StandardEnvironment(),
            "", "qwen-plus", "", 4, 1);

        assertEquals(List.of("default", "gateway"), List.copyOf(registry.refs()));
        assertEquals("qwen-plus", registry.require("default").model().getModelName());
        OpenAiCompatibleChatModel compatible = assertInstanceOf(
            OpenAiCompatibleChatModel.class, registry.require("gateway").model());
        assertEquals("gateway-model", compatible.getModelName());
        assertEquals(3, registry.require("gateway").maxIters());
        assertEquals(2, registry.require("gateway").maxRetries());
    }

    @Test
    void openAiCompatibleProviderRequiresBaseUrlAndKnownProvider() {
        AgentModelsProperties properties = new AgentModelsProperties();
        properties.setModelRefs(List.of("default", "gateway"));
        Map<String, AgentModelsProperties.ModelConfig> models = new LinkedHashMap<>();
        models.put("default", modelConfig("qwen-plus", "synthetic-key", null));
        AgentModelsProperties.ModelConfig gateway =
            modelConfig("gateway-model", "synthetic-key", null);
        gateway.setProvider("openai-compatible");
        gateway.setBaseUrl(" ");
        models.put("gateway", gateway);
        properties.setModels(models);

        IllegalStateException missingBaseUrl = assertThrows(
            IllegalStateException.class,
            () -> AgentScopeRuntimeConfiguration.buildModelRegistry(
                properties, new StandardEnvironment(),
                "", "qwen-plus", "", 4, 1));
        assertTrue(missingBaseUrl.getMessage().contains("base-url is required"));

        gateway.setBaseUrl("http://127.0.0.1:9/v1");
        gateway.setProvider("not-a-provider");
        IllegalStateException unknown = assertThrows(
            IllegalStateException.class,
            () -> AgentScopeRuntimeConfiguration.buildModelRegistry(
                properties, new StandardEnvironment(),
                "", "qwen-plus", "", 4, 1));
        assertTrue(unknown.getMessage().contains("Unsupported model provider"));
    }

    @Test
    void excludesKnowledgeSearchToolProviderFromHostToolsToPreventDoubleRegistration() {
        KnowledgeSearchIndex emptyIndex = new KnowledgeSearchIndex() {
            @Override
            public void replaceDocumentIndex(
                String documentId,
                List<com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry> entries
            ) {
            }

            @Override
            public void upsertChunkIndex(
                com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry entry
            ) {
            }

            @Override
            public void deleteChunkIndex(
                String tenantId,
                String workspaceId,
                String kbId,
                String documentId,
                String chunkId
            ) {
            }

            @Override
            public void deleteDocumentIndex(String documentId) {
            }

            @Override
            public void updateChunkEnabled(
                String tenantId,
                String workspaceId,
                String kbId,
                String documentId,
                String chunkId,
                boolean enabled,
                java.time.Instant now
            ) {
            }

            @Override
            public List<com.agentx.platform.core.knowledge.search.KnowledgeSearchCandidate>
                findCandidates(
                    KnowledgeSearchScope scope,
                    String embeddingModel,
                    int dimensions,
                    int maxCandidates
                ) {
                return List.of();
            }
        };
        KnowledgeSearchToolProvider knowledgeProvider = new KnowledgeSearchToolProvider(
            new KnowledgeHybridSearcher(
                emptyIndex, new ContractEmbeddingClient(), new KnowledgeTokenizer()));
        ReadOnlyToolProvider runtimeTools =
            AgentScopeRuntimeConfiguration.assembleRuntimeTools(
                List.of(knowledgeProvider),
                knowledgeProvider,
                ConnectorAccessPolicy.allowAll());
        RuntimeRequest request = new RuntimeRequest(
            "run_kb", "sess_kb", "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", Map.of(), List.of(), java.util.Set.of(),
            AgentRunConfiguration.of(
                1, "prompt", "default", List.of("knowledge_search"),
                List.of("kb_1"), 5, 0.0, 4_000));

        assertEquals(List.of("knowledge_search"), runtimeTools.toolsFor(request).stream()
            .map(tool -> tool.descriptor().name())
            .toList());
    }

    private static AgentModelsProperties.ModelConfig modelConfig(
        String model,
        String apiKey,
        String apiKeyEnv
    ) {
        AgentModelsProperties.ModelConfig config = new AgentModelsProperties.ModelConfig();
        config.setModel(model);
        config.setApiKey(apiKey);
        config.setApiKeyEnv(apiKeyEnv);
        return config;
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
