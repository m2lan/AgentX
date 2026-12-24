# ADR 0012：取消信号传播与运行时中断

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0003](0003-async-runs-and-event-streams.md)、[ADR 0004](0004-run-leases-and-recovery.md)、[ADR 0011](0011-write-tool-approvals.md)

## 背景

v0.11 的取消只在下一次事件写入或租约检查时才生效：如果模型长时间不产流式增量、处于长同步调用，或工具线程正在阻塞，取消后 run 立即在库里变为 `CANCELLED`，但 worker 线程、模型 HTTP 连接和工具线程仍可能继续挂起直到 5 分钟超时，白白占用并发槽位。

## 决策

### 1. RunService 监听持久化状态并取消 Reactor 上游

`RunService` 新增 `cancelCheckInterval`（配置 `agentx.run.cancel-check-interval-ms` / `AGENTX_RUN_CANCEL_CHECK_INTERVAL_MS`，默认 `250ms`）。在 `executeClaimed` 中：

```text
runtime.stream(request)
    .takeUntilOther(cancelSignal(runId))
    .timeout(runtimeTimeout)
```

`cancelSignal` 用 `Flux.interval` 在 `Schedulers.boundedElastic()` 上按间隔读取 `RunStore.findById(runId)`。当 run 不再处于 `RUNNING`（被取消、被租约回收置为 `FAILED` 或其他终态）时，发射一次并调用 `runtime.interrupt(runId)`，随后 `takeUntilOther` 取消上游订阅。`blockLast()` 返回后检查持久化状态，非 `RUNNING` 直接返回当前 run，不写 `succeed`/`fail`。

设计要点：

- **快运行零额外查询**：`Flux.interval` 首次发射在一个 `cancelCheckInterval` 之后，300ms 内完成的 run 不会触发任何额外轮询，取消订阅时 interval 随之释放。
- **数据库读取瞬时异常不误杀运行**：`isRunRunning` 读库异常时按“仍在运行”处理，下一周期重试。
- **超时语义不变**：`timeout(runtimeTimeout)` 保留，超时同样通过 Reactor 取消上游。

### 2. AgentRuntime 端口与 AgentScope 双通道中断

`AgentRuntime` 新增 `default void interrupt(String runId)`，默认空实现（Echo 或自定义无状态运行时不受影响）。

`AgentScopeRuntime` 在每次订阅期间维护本实例的 `activeCalls`（`runId -> (ReActAgent, RuntimeContext)`，`putIfAbsent` 防同 run 并发重复流，订阅结束/取消的 `doFinally` 中按实例移除并 `agent.close()`）：

1. `interrupt(runId)` 调用 AgentScope 原生 `agent.interrupt(context)`，触发其 `InterruptControl` 在推理/动作步骤间的检查；
2. 订阅取消沿 `streamEvents` 的 `sink.onCancel(lifecycleDisposable)` 取消内部模型调用与生命周期 Mono。

由于订阅已被取消且 run 已非 `RUNNING`，AgentScope 中断恢复提示文本（`"I noticed that you have interrupted me..."`）即使产生也会被丢弃或被租约/状态 fencing 拒绝，不会写入回复或公共事件。

### 3. 工具线程可中断执行与 HTTP 请求取消

此前 `Mono.fromCallable(...).subscribeOn(boundedElastic)` 被取消时只丢弃结果，不会中断正在运行的 `Callable` 线程。现在改为 `interruptibleCall`：工具逻辑包装在 `FutureTask` 中提交到 `boundedElastic`，`MonoSink.onDispose` 绑定 `task.cancel(true)` 与调度句柄 `dispose()`，因此取消订阅或超时**会中断执行工具的线程**。

同时：

- HTTP 连接器（只读与写）改用 `client.sendAsync(...)` + 带请求超时的 `future.get(...)`；捕获 `InterruptedException` 时执行 `future.cancel(true)` 取消底层 JDK HTTP 交换、恢复线程中断标记，返回固定安全错误 `"Tool request was interrupted"`。超时返回固定 `"HTTP tool request timed out"`。
- `ToolApprovalService` 轮询循环顶部检查 `Thread.currentThread().isInterrupted()`，被中断立即取消 PENDING 审批并返回 `CANCELLED`。
- 已批准但尚未开始执行、且工具线程已处于中断状态时，写桥接不调用 `WriteTool.invoke`，审批记录保留 `APPROVED`（不标为 `FAILED`，因为没有执行尝试；供人工对账，与 ADR 0011 的未知结果语义一致）。

## 边界与保证

- **协作式取消而非回滚**：已经开始的外部写操作不会被回滚；已经通过审批并开始执行的写仍按“可能已发生”处理。
- **仅本实例直接中断**：`AgentRuntime.interrupt` 只作用于当前实例内存中的活动 run；跨实例取消通过数据库状态 + 本 worker 的 `cancelCheckInterval` 轮询在约一个检查间隔内生效，不依赖广播。
- **不自动重跑失联 run**：租约过期导致 `FAILED` 时同样触发 `cancelSignal` 停止底层执行，但平台仍不会自动重试。

## 验证

- `RunServiceCancellationTest`（4 个，core）：取消使 `Flux.never()` 挂起模型在 2 秒内退出且上游 `onCancel` 触发、`interrupt` 被调用、只产生 `run.cancelled`；租约过期回收 `FAILED` 同样解除挂起订阅；无取消时 `runtimeTimeout` 仍按超时失败；非法检查间隔启动即失败。
- `AgentScopeRuntimeCancellationTest`（2 个）：订阅 dispose 后阻塞在 `Thread.sleep(30_000)` 的只读工具在 3 秒内收到线程中断；`interrupt` 在运行前/运行后调用均安全无副作用。
- `HttpWriteToolTest.directThreadInterruptionAbortsBlockingWriteRequest`：上游 HTTP 挂起 5 秒，中断调用线程后约毫秒级返回 `"Tool request was interrupted"`。
