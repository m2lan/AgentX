package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentScopeRuntimeCancellationTest {

    @Test
    void disposingTheFluxInterruptsABlockingToolThread() throws Exception {
        CountDownLatch toolEntered = new CountDownLatch(1);
        AtomicBoolean threadInterrupted = new AtomicBoolean();
        ReadOnlyTool blockingTool = new ReadOnlyTool() {
            @Override
            public ToolDescriptor descriptor() {
                return new ToolDescriptor("slow_lookup", "Slow lookup", Map.of(
                    "type", "object", "properties", Map.of()));
            }

            @Override
            public ToolResult invoke(ToolInvocation invocation) {
                toolEntered.countDown();
                try {
                    Thread.sleep(30_000);
                    return ToolResult.success("finished after 30s");
                } catch (InterruptedException e) {
                    threadInterrupted.set(true);
                    Thread.currentThread().interrupt();
                    return ToolResult.failure("interrupted");
                }
            }
        };

        Model model = new Model() {
            private final AtomicInteger calls = new AtomicInteger();

            @Override
            public Flux<ChatResponse> stream(
                List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                if (calls.incrementAndGet() == 1) {
                    return Flux.just(ChatResponse.builder()
                        .id("r1")
                        .content(List.<ContentBlock>of(ToolUseBlock.builder()
                            .id("call_slow").name("slow_lookup").input(Map.of()).build()))
                        .finishReason("tool_calls")
                        .build());
                }
                return Flux.never();
            }

            @Override
            public String getModelName() {
                return "cancel-test-model";
            }
        };

        AgentScopeRuntime runtime = new AgentScopeRuntime(
            model, "system", 4, 1, request -> List.of(blockingTool));

        AtomicReference<String> errorRef = new AtomicReference<>();
        Disposable subscription = runtime.stream(new RuntimeRequest(
                "run_cancel_1", "sess_cancel_1", "tenant-a", "workspace-1",
                "alice", "agent-1", "lookup", Map.of()))
            .doOnError(e -> errorRef.set(String.valueOf(e)))
            .subscribe(value -> { }, error -> { });

        assertTrue(toolEntered.await(5, TimeUnit.SECONDS), "tool must start before cancelling");
        subscription.dispose();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!threadInterrupted.get() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(threadInterrupted.get(),
            "disposing runtime Flux must interrupt the blocking tool thread");
    }

    @Test
    void explicitInterruptDoesNotThrowBeforeDuringOrAfterAStream() {
        Model instantModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(
                List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                    .id("ok")
                    .content(List.of(TextBlock.builder().text("done").build()))
                    .finishReason("stop")
                    .build());
            }

            @Override
            public String getModelName() {
                return "instant";
            }
        };
        AgentScopeRuntime runtime = new AgentScopeRuntime(instantModel, "system", 4, 1);
        RuntimeRequest request = new RuntimeRequest(
            "run_interrupt_safe", "sess_1", "tenant-a", "workspace-1",
            "alice", "agent-1", "hi", Map.of());

        runtime.interrupt("run_interrupt_safe"); // no active call: no-op
        List<RuntimeOutput> out = runtime.stream(request).collectList().block(Duration.ofSeconds(5));
        runtime.interrupt("run_interrupt_safe"); // after completion: cleaned up, no-op

        assertFalse(out.isEmpty());
        assertTrue(out.stream().anyMatch(RuntimeOutput.TextDelta.class::isInstance));
    }
}
