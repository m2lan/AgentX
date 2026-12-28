package com.agentx.platform.server.runtime;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;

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
        List<String> tools = toolChain.readOnly().toolsFor(request).stream()
            .map(tool -> tool.descriptor().name())
            .sorted()
            .toList();
        String summary = "contract version=" + version
            + " prompt=" + promptDigest(prompt)
            + " tools=" + (tools.isEmpty() ? "none" : String.join(",", tools));
        if (request.input().startsWith("slow:")) {
            Flux<RuntimeOutput> ticks = Flux.interval(Duration.ofMillis(150))
                .take(60)
                .map(index -> (RuntimeOutput) new RuntimeOutput.TextDelta(
                    "tick" + (index + 1) + " "));
            return Flux.concat(
                Flux.just((RuntimeOutput) new RuntimeOutput.TextDelta(summary + " ")),
                ticks);
        }
        return Flux.just((RuntimeOutput) new RuntimeOutput.TextDelta(summary));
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
