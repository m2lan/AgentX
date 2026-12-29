package com.agentx.platform.server.runtime;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.RetrievalCitationSource;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic test model for console/debug verification. It reports the
 * published version, a SHA-256 prefix of the system prompt it actually
 * received and the read-only tool names the authorization chain exposed. It is
 * only selected by agentx.runtime=contract and never calls a real model or a
 * write tool.
 */
public final class ContractTestRuntime implements AgentRuntime {

    private final RuntimeToolChain toolChain;

    public ContractTestRuntime(RuntimeToolChain toolChain) {
        this.toolChain = toolChain;
    }

    @Override
    public Flux<RuntimeOutput> stream(RuntimeRequest request) {
        String prompt = request.agentConfig() == null
            ? "global"
            : request.agentConfig().systemPrompt();
        long version = request.agentConfig() == null
            ? 0L
            : request.agentConfig().version();
        List<ReadOnlyTool> authorized = toolChain.readOnly().toolsFor(request);
        List<String> tools = authorized.stream()
            .map(tool -> tool.descriptor().name())
            .sorted()
            .toList();
        String summary = "contract version=" + version
            + " prompt=" + promptDigest(prompt)
            + " tools=" + (tools.isEmpty() ? "none" : String.join(",", tools));
        ReadOnlyTool knowledgeTool = authorized.stream()
            .filter(tool -> "knowledge_search".equals(tool.descriptor().name()))
            .findFirst().orElse(null);
        List<RetrievalCitation> citations = List.of();
        boolean knowledgeSuccess = true;
        if (knowledgeTool != null) {
            ToolInvocation invocation = new ToolInvocation(
                "contract_knowledge",
                "knowledge_search",
                Map.of("query", request.input()),
                new ToolInvocationContext(
                    request.runId(), request.sessionId(), request.tenantId(),
                    request.workspaceId(), request.externalUserId(), request.agentId(),
                    request.roles()));
            ToolResult result = knowledgeTool.invoke(invocation);
            knowledgeSuccess = result.success();
            if (knowledgeTool instanceof RetrievalCitationSource source) {
                List<RetrievalCitation> drained = source.drainCitations("contract_knowledge");
                if (drained != null) {
                    citations = drained;
                }
            }
            summary = summary + " knowledge_hits=" + citations.size();
        }
        final List<RetrievalCitation> evidence = citations;
        final String rendered = summary;
        if (request.input().startsWith("slow:")) {
            Flux<RuntimeOutput> ticks = Flux.interval(Duration.ofMillis(150))
                .take(60)
                .map(index -> (RuntimeOutput) new RuntimeOutput.TextDelta(
                    "tick" + (index + 1) + " "));
            return Flux.concat(
                Flux.just((RuntimeOutput) new RuntimeOutput.TextDelta(rendered + " ")),
                ticks);
        }
        if (knowledgeTool == null) {
            return Flux.just((RuntimeOutput) new RuntimeOutput.TextDelta(rendered));
        }
        return Flux.just(
            (RuntimeOutput) new RuntimeOutput.ToolCallStarted(
                "contract_knowledge", "knowledge_search"),
            (RuntimeOutput) new RuntimeOutput.RetrievalCompleted(
                "contract_knowledge", evidence),
            knowledgeSuccess
                ? (RuntimeOutput) new RuntimeOutput.ToolCallCompleted(
                    "contract_knowledge", "knowledge_search")
                : (RuntimeOutput) new RuntimeOutput.ToolCallFailed(
                    "contract_knowledge", "knowledge_search"),
            new RuntimeOutput.TextDelta(rendered));
    }

    static String promptDigest(String prompt) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((prompt == null ? "" : prompt).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
