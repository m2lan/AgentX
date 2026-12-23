package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.Model;
import reactor.core.publisher.Flux;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AgentScope ReActAgent adapter.
 *
 * <p>The platform always sees its own {@link RuntimeOutput} values. AgentScope
 * events, state and message classes do not cross this class. A fresh agent is
 * created per subscription because AgentScope agents hold per-conversation
 * state; the configured {@link Model} instance is shared.</p>
 */
public final class AgentScopeRuntime implements AgentRuntime {

    private final Model model;
    private final String systemPrompt;
    private final int maxIters;
    private final int maxRetries;

    public AgentScopeRuntime(Model model, String systemPrompt, int maxIters) {
        this(model, systemPrompt, maxIters, 1);
    }

    public AgentScopeRuntime(Model model, String systemPrompt, int maxIters, int maxRetries) {
        this.model = Objects.requireNonNull(model, "model");
        if (systemPrompt == null || systemPrompt.isBlank()) {
            throw new IllegalArgumentException("systemPrompt must not be blank");
        }
        if (maxIters < 1 || maxIters > 50) {
            throw new IllegalArgumentException("maxIters must be between 1 and 50");
        }
        if (maxRetries < 1 || maxRetries > 10) {
            throw new IllegalArgumentException("maxRetries must be between 1 and 10");
        }
        this.systemPrompt = systemPrompt;
        this.maxIters = maxIters;
        this.maxRetries = maxRetries;
    }

    @Override
    public Flux<RuntimeOutput> stream(RuntimeRequest request) {
        return Flux.defer(() -> {
            ReActAgent agent = ReActAgent.builder()
                .name("agentx-assistant")
                .description("AgentX Platform runtime")
                .sysPrompt(systemPrompt)
                .model(model)
                .maxIters(maxIters)
                .maxRetries(maxRetries)
                .build();
            RuntimeContext context = RuntimeContext.builder()
                .sessionId(request.sessionId())
                .userId(request.tenantId() + ":" + request.externalUserId())
                .put("agentx.runId", request.runId())
                .put("agentx.tenantId", request.tenantId())
                .put("agentx.workspaceId", request.workspaceId())
                .put("agentx.agentId", request.agentId())
                .build();

            AtomicBoolean sawDelta = new AtomicBoolean(false);
            AtomicReference<String> finalText = new AtomicReference<>();
            Flux<RuntimeOutput> events = agent
                .streamEvents(new UserMessage(request.input()), context)
                .handle((event, sink) -> {
                    if (event instanceof TextBlockDeltaEvent delta) {
                        String text = delta.getDelta();
                        if (text != null && !text.isEmpty()) {
                            sawDelta.set(true);
                            sink.next(new RuntimeOutput.TextDelta(text));
                        }
                    } else if (event instanceof AgentResultEvent result) {
                        Msg message = result.getResult();
                        if (message != null) {
                            finalText.set(message.getTextContent());
                        }
                    } else if (event instanceof ExceedMaxItersEvent) {
                        sink.error(new IllegalStateException("AgentScope exceeded max iterations"));
                    }
                });

            // A non-streaming or partially streaming provider may expose only the
            // final AgentResultEvent. Emit it only when no text delta was seen.
            Flux<RuntimeOutput> fallback = Flux.defer(() -> {
                if (sawDelta.get()) {
                    return Flux.empty();
                }
                String text = finalText.get();
                return text == null || text.isEmpty()
                    ? Flux.empty()
                    : Flux.just(new RuntimeOutput.TextDelta(text));
            });
            return events.concatWith(fallback)
                .doFinally(signal -> agent.close());
        });
    }
}
