package com.agentx.platform.server.runtime;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * Walking-skeleton runtime. It proves the token -> session -> run -> event path
 * without requiring a model provider. It is not a production agent runtime.
 */
@Component
@ConditionalOnProperty(name = "agentx.runtime", havingValue = "echo", matchIfMissing = true)
public class EchoAgentRuntime implements AgentRuntime {

    private static final int CHUNK_SIZE = 8;

    @Override
    public Flux<RuntimeOutput> stream(RuntimeRequest request) {
        String reply = "AgentX echo: " + request.input();
        return Flux.range(0, (reply.length() + CHUNK_SIZE - 1) / CHUNK_SIZE)
            .map(index -> reply.substring(
                Math.min(index * CHUNK_SIZE, reply.length()),
                Math.min((index + 1) * CHUNK_SIZE, reply.length())))
            .map(RuntimeOutput.TextDelta::new);
    }
}
