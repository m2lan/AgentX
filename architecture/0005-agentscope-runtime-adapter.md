# ADR 0005：AgentScope Java 运行时适配器

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0003](0003-async-runs-and-event-streams.md)、[ADR 0004](0004-run-leases-and-recovery.md)

> v0.6 补充：AgentScope 适配器已增加宿主授权的只读工具桥接，见 [ADR 0006](0006-read-only-tools.md)。下文“没有注册工具”等描述保留为 v0.5 当时的状态；仍没有写工具、审批、RAG 或多轮记忆。

> v0.8 补充：`RuntimeRequest.history` 已把同一会话的最近成功文本交换传给 AgentScope；每轮仍创建新 `ReActAgent`，并没有持久化 Agent 内存或增加 RAG/长期记忆。详见 [ADR 0008](0008-controlled-conversation-history.md)。

> v0.9 补充：AgentScope `ModelCallEndEvent` 的 provider usage 已映射为平台 `ModelUsage` / `model.usage` 事件，并参与可选的 run token 预算。详见 [ADR 0009](0009-model-usage-and-token-budget.md)。

## 背景

v0.4 之前只有 Echo 运行时，能验证令牌、状态机、持久化和 SSE，却没有真实模型执行。平台需要一个可替换的运行时边界：真实模型增量必须进入平台自己的 `RuntimeOutput`，框架事件、状态和凭证不能泄漏到公共协议或核心领域。

## 决策

### 1. 固定 AgentScope Java 2.0.5 稳定版

新增独立模块 `agentx-runtime-agentscope`，依赖 `agentscope-core` 与 `agentscope-extensions-model-dashscope`，两者版本由根 POM 的 `agentscope.version=2.0.5` 固定。2.1 仍是 beta，不跟随。

适配器只实现 `AgentRuntime`：

```text
agentx-runtime-agentscope ──► agentx-core ──► agentx-protocol
```

Spring 配置留在 `agentx-server` 的 `AgentScopeRuntimeConfiguration`；核心与公共协议不导入 AgentScope。

### 2. 使用 ReActAgent + DashScopeChatModel，不引入 Harness

适配器使用 `ReActAgent` 和 `DashScopeChatModel` 的最小纯文本路径。本轮没有注册工具、RAG、长期记忆、任务列表或 Harness 的权限/沙箱能力。因此它不能执行任何业务动作。

- `agentx.runtime=agentscope` 才启用；默认仍为 `echo`。
- `DASHSCOPE_API_KEY` 缺失时启动失败，不静默回退 Echo。
- 模型名、`base-url`、系统提示词、`max-iters`（默认 4）、`max-retries`（默认 1）可配置。
- 模型默认开启流式。AgentScope 的 `maxRetries` 不接受 0，因此保留最小 1 次；这是模型调用层的重试，不是整个 run 的自动重试。
- 不把 API Key、AgentScope 异常或请求消息写入日志。

### 3. 每轮运行创建新 Agent，模型实例共享

每次订阅创建一个 `ReActAgent`，完成后关闭。AgentScope 的 Agent 实例持有会话状态，不能跨租户、跨用户或跨并发 run 共用；新 Agent 保证上一轮的消息不会泄漏到下一轮。DashScope 的 `Model` 实例不持有平台会话状态，在适配器内共享。

当前 `RuntimeRequest` 只有当前输入，没有完整对话历史。因此该版本的 AgentScope 是**单轮纯文本执行**，不应宣称具备多轮记忆。后续要把受控、持久化的会话历史放进 `RuntimeRequest`，而不是把 Agent 实例常驻在内存。

AgentScope 的 sessionId 和 userId 取自认证后的 `RuntimeRequest`；租户、工作区、Agent、run 也作为带 `agentx.` 前缀的附带上下文传入。模型参数、工具或用户输入不能覆盖这些归属。

### 4. 只映射有依据的文本增量

适配器消费 `ReActAgent.streamEvents(...)`：

- `TextBlockDeltaEvent` 的非空 `delta` → `RuntimeOutput.TextDelta`；
- 空文本块不产生事件；
- `ThinkingBlockDeltaEvent` 不发送，避免把模型内部推理泄漏给客户端；
- 工具事件本轮不可能出现；以后有工具也必须先经过平台工具事件、权限和确认，而不是直接透传；
- 若没有收到任何文本 delta，但最终 `AgentResultEvent` 有文本，则以一次文本增量兜底（同时避免重复发送）；
- 超过 `max-iters` 的 `ExceedMaxItersEvent` 转为运行时错误，由平台状态机写失败事件。

平台 worker 仍然逐条把 delta 持久化，SSE 仍只读持久化后的 `RunEvent`。适配器没有伪造流式，也不把最终文本提前切片。

### 5. 取消与租约边界保持平台所有

AgentScope 没有获得取消控制权。用户取消或租约过期仍然由平台状态机 fencing；失去租约的 worker 不能再写下一段文本。Reactor 取消传播或 worker 结束时会关闭 AgentScope Agent，但目前没有把平台取消信号接到 `ReActAgent.interrupt()`，因此不保证立即中断正在等待的 HTTP 请求。

如果后续要接中断，必须验证：只中断当前 run 的 AgentScope 实例、不误伤共享 Model、不产生重复终态事件，并保留租约 fencing。

## 验证

- 新增 `agentx-runtime-agentscope` 的 3 个测试，用实现 `Model` 的脚本化假模型驱动真实 AgentScope `ReActAgent` 事件链：映射文本增量、忽略空块、错误传播。
- 2 个配置测试：缺失 API Key 时快速失败；有合成配置时创建 `AgentScopeRuntime`，不调用网络。
- 现有 43 个核心/JDBC/服务测试继续通过，共 **48 tests / 0 failures / 0 errors**。
- **未进行真实 DashScope 在线验收**：没有使用真实 API Key 发起模型调用，因此网络、鉴权、模型名、区域端点和计费的最终表现仍待确认。

## 已知限制

1. 单轮纯文本；没有工具、RAG、结构化输出或多模态。
2. 没有 token 用量、首 token 延迟、模型耗时、预算或配额落库；无法据此做生产计费。
3. 系统提示词是全局配置，尚无按 Agent/租户版本化、审批或审计。
4. 模型接口的 SDK 级重试是最小 1 次；平台级重试和副作用幂等策略仍未实现。
5. 没有把平台取消信号接入 `interrupt()`，也没有请求级超时/活跃度监控。
6. AgentScope 引入的依赖由 Maven 解析；升级版本必须重新跑流式事件、错误、取消和租约测试。
7. 真实 provider 的限流、上下文窗口超限、安全审核拒绝和网络异常仍只会走通用 `run.failed`。
