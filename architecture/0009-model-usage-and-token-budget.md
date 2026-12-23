# ADR 0009：模型用量事件与每 run token 预算

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0005](0005-agentscope-runtime-adapter.md)、[ADR 0008](0008-controlled-conversation-history.md)

## 背景

AgentScope 的模型响应已经包含 token 用量，但平台之前只保留文本 delta 和工具生命周期，调用方无法知道资源消耗。一个无上限的 run 还可能在同一工具循环里反复调用模型，造成无法接受的费用。需要先把“用量事实”公开为平台事件，再提供一个有界且可解释的 run 级安全阀。

## 决策

### 1. 平台自有 `ModelUsage` 输出

核心新增顶层 `ModelUsage implements RuntimeOutput`，字段为：

```text
modelCallId, modelName,
inputTokens, outputTokens, cachedTokens, cacheCreationTokens,
reasoningTokens, toolUsePromptTokens, totalTokens, timeSeconds
```

数值必须有限且非负。`totalTokens` 采用 provider/AgentScope 计算的总量，不用平台自行猜测；缓存、推理等字段保留 provider 语义，不假设它们是否重复计入输入。`timeSeconds` 是 provider 报告值，不是平台端到端延迟。prompt、文本、工具参数/结果、模型原始对象不在类型中。

### 2. 只映射 AgentScope 模型调用结束事件

AgentScope 适配器监听 `ModelCallEndEvent`，读取 `getReplyId()`、`getUsage()` 和当前模型名，映射为 `ModelUsage`。AgentScope 的 `ReasoningContext` 对每次模型调用收集该次响应 chunk 的最终 usage，因此工具循环中的多次 `ModelCallEndEvent` 各自产生一条平台输出，不会把整个 run 的累计值误当一次调用。缺少 usage（null）不产生伪造记录；负值防御性归零，非有限时间归零。

`ModelUsage` 是 `RuntimeOutput` 的另一种输出，不是文本。模型调用结束时生成，不新增公共协议对 AgentScope 的依赖。

### 3. 占用现有 `data` 事件存储，不改 schema

`RunEventTypes.MODEL_USAGE = "model.usage"`，复用现有 `RunEvent.data` / `agentx_run_event.data_json`，不新增数据库列。`ModelUsage.toEventData()` 是唯一的事件 payload 构造入口，避免字段漂移。`RunStore.appendModelUsage` 和工具事件一样：

- 要求当前 worker 持有未过期的 RUNNING 租约；
- 条件更新 `version` 获取写锁；
- 同事务追加 `model.usage` 事件；
- JSON 只包含调用 id、模型名和数值用量。

事件按实际到达顺序排序；`model.usage` 可能在对应文本 delta 之后、终态事件之前，也可能因错误或取消而缺失。客户端应按 `sequence` 消费，不应假定一次 run 只有一条用量事件。

### 4. run 级累计预算

新增配置：

```text
agentx.run.max-total-tokens: 0        # 0 = 不限制
AGENTX_RUN_MAX_TOTAL_TOKENS
```

`RunService` 在每次收到 `ModelUsage` 时先写入 `model.usage` 事件，再累加 `totalTokens`。累计值**超过**上限（等于上限仍允许）时，从输出消费回调抛出内部终止信号，停止后续上游输出并将 run 置为 `FAILED`：

```text
error = "Run token budget exceeded"
```

已记录的 `model.usage` 事件不删除；已收到的文本保留为 `reply` 部分回复；终态事件为 `run.failed`。预算检查发生在模型调用结束之后，无法阻止这次调用已经产生的 token，但会阻止工具循环继续发起下一次模型调用。缺失 usage 的调用不会计入预算，平台不从文本长度估算 token。

预算仅作用于当前 run；不是租户级配额、并发限流或历史/输入的 token 窗口。`ConversationHistoryPolicy` 的字符预算与此独立。

### 5. 错误与取消优先级

- 若超预算与平台取消竞争，`failIfStillRunning` 保持取消优先：已经取消的 run 不会被改成 `FAILED`。
- 若写入用量事件时失去租约或发生持久化错误，不会把它误归为模型预算问题；沿用现有 `PersistenceFailure`/租约冲突路径。
- 模型调用可能已经由 provider 计入费用；平台只记录 provider 已报告数据。不要把该机制当调用前预估或费用账单。

## 验证

- 核心新增 2 个测试：`model.usage` 的公开 data 字段完整、等于预算仍成功；累计超预算时保留两次用量事件、保留部分回复、最终 `run.failed` 且错误固定。
- AgentScope 假模型测试验证一次模型调用的 usage 映射（输入/输出/总数/耗时/modelName/modelCallId）。
- JDBC 新增测试验证 `model.usage` 写入 `data_json`、数值往返和错误 worker 的租约拒绝。
- HTTP/SSE 集成测试以测试 runtime 发出两条 `model.usage` 和超预算输出，验证 JSON、SSE 和 `AGENTX_RUN_MAX_TOTAL_TOKENS` 的 Spring 配置路径。
- 全量 **79 tests / 0 failures / 0 errors**。

## 已知限制

1. 仅使用 provider 报告 usage；缺失/为 0 时不估算 token，也不对这些调用扣预算。
2. 没有价格表、币种、成本计算、按用户/租户配额或告警；事件仅提供原始 token 计数和 provider 自报耗时。
3. 预算在模型调用结束后检查，可能超支一笔调用的 token；不做调用前上下文长度/token 预估，也没有自动重试/降级。
4. 没有把用量汇总到 RunView 或监控/时间序列系统，客户端需要按 `model.usage` 事件聚合；缓存/推理 token 的去重语义依赖 provider。
5. 预算仅按 `totalTokens` 的 run 总上限，不区分输入/输出/缓存价格，不限制工具调用次数或 wall-clock 成本。
6. 超预算终止依赖停止消费 runtime 输出；已经开始的底层 HTTP 工具或模型请求不保证被立即中断，取消仍是协作式。
7. 本轮无 schema 变更；版本化迁移仍缺失。真实 DashScope 在线验收仍未完成。
