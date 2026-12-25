# ADR 0031：审批等待释放 worker 槽位

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0011](0011-write-tool-approvals.md)、[ADR 0012](0012-cancellation-propagation-and-interruption.md)、[ADR 0028](0028-batch-approval-decisions.md)

## 背景

写工具调用前必须得到持久化审批。v0.11 的 `ToolApprovalService.requestApproval` 在工具调用线程里轮询审批行，`RunService` 的 `Flux.blockLast()` 又把 worker 线程占住，因此一个等待人工批准的 run 会占用 `agentx.worker.concurrency` 的一个执行槽位。并发为 1 时，等待审批的 run 会把其他 run 全部堵在队列里，直到审批 TTL 或超时。批量审批（v0.26）只改变决定的提交方式，没有改变等待本身占用槽位的问题。

真正“持久化挂起/恢复”需要把 AgentScope 的中间 ReAct 消息状态（含不能公开的思考块/原始工具参数与结果）持久化，并保证恢复后不重复执行写操作；当前边界不允许这样做，v0.29 不做。本 ADR 只解决三个可以独立验证的问题：等待期间释放执行槽位、等待结束重新取得槽位、等待/取消/异常路径不泄漏或重复释放 permit。

## 决策

### 1. 核心：一个只供观察的等待监听器

`agentx-core` 新增 `ToolApprovalWaitListener`，包含 `approvalWaitStarted(runId)` / `approvalWaitEnded(runId)` 两个方法，并提供 `none()` 空实现。

- `ToolApprovalService.requestApproval` 在 `approvals.createPending(...)` 成功后调用 `approvalWaitStarted`，在包含轮询循环的 `try/finally` 中调用 `approvalWaitEnded`。每对 start/end 只调用一次；无论结果是 APPROVED、REJECTED、EXPIRED、CANCELLED、线程中断还是轮询异常都会走结束回调。
- 监听器是**观察者，不是授权或状态机的一部分**：它抛出的 `RuntimeException` 被忽略，审批决定、取消、过期、审计事件和幂等语义完全保持原样。它不写库、不产生公共事件，也不接收参数/结果。
- 等待仍然是阻塞轮询；`requestApproval` 的返回值仍是唯一的写工具执行门禁。`ToolApprovalWaitListener` 不提供“挂起后可恢复”的句柄，不跨进程，不改变 run 状态（保持 `RUNNING`）或审批 TTL。

### 2. Worker：槽位账本与 `max-active-runs`

`agentx-server` 新增 `WorkerSlots implements ToolApprovalWaitListener`，由 `PlatformConfiguration.workerSlots` 创建并同时注入 `RunWorker` 与 `ToolApprovalService`。

- 初始化一个 `Semaphore(agentx.worker.concurrency)`。`RunWorker.poll` 用 `claimCapacity() = min(可用 permit, maxActiveRuns - 已注册 run 数)` 决定最多领取多少条 queued run；领取前 `tryReserve()`，store claim 失败则 `releaseReservation()`，claim 成功后 `register(runId)`，run 执行完（含异常）在 finally 中 `finish(runId)`。
- `approvalWaitStarted(runId)` 在对应 run 仍注册且未结束时把它的 permit 归还（只归还一次）；`approvalWaitEnded(runId)` 在 `waiting` 计数归零后重新 `acquire()`，取得 permit 后才返回，因此 run 不会在仍处于等待时占用槽位，也不会在没有 permit 时继续执行。等待期间开始另一个等待（并发工具调用）时按计数处理，最后一个等待结束才重新取得一个 permit。
- 等待中的 run 仍留在 `RunWorker.active` 中，**心跳/租约续期继续生效**；它仍是 `RUNNING`，取消、超时、审批 TTL、租约过期等既有规则不变。`RunWorker` 的线程池从固定 `concurrency` 改为 cached pool；同时存在的任务数由 `maxActiveRuns` 上限约束（`maxActiveRuns >= concurrency`），所以释放 permit 后新领取的 run 不会因为没有线程而被饿死。
- `agentx.worker.max-active-runs` 是新增配置，默认 `0` 表示 `2 × agentx.worker.concurrency`，显式值必须不小于 concurrency。它同时约束执行中和等待审批中的 run 数，防止“每个等待都释放 permit → 无限领取新 run → 无限等待线程”的失控；`claimCapacity()` 也把等待中的注册数计入。
- 槽位账本处理三种竞争：等待时 run 被取消/结束、等待结束时已 `finish`、等待结束时被中断。`finish` 只释放仍持有的 permit；已经因等待归还的 permit 不重复释放；在 `acquire` 中被中断时保留中断标志且不取得 permit，后续 `finish` 也不会误释放。等待结束后如果另一个等待已开始，取得 permit 后归还并等最后一个等待结束。

### 3. 边界

- 没有新表、列、迁移、公共 HTTP 路由、响应字段或事件；schema 版本仍为 5。
- 没有引入可跨重启恢复的挂起状态：进程重启/租约过期仍按既有规则把 RUNNING run 标为 FAILED，不自动重跑（避免重复写副作用）。等待线程仍在内存中阻塞（`max-active-runs` 约束其上限）；没有数据库驱动的“恢复等待”或跨实例唤醒。
- 审批通过到工具真正运行之间的空档可能因重新取得 permit 而等待；这不改变审批有效性，也不放宽任何授权、四眼或幂等检查。等待超时后仍走原来的 `EXPIRED` 路径，不会因为释放过槽位而重试写操作。
- `POST /v1/approvals/batch-decide` 的语义没有变化：它本身不直接操作 worker 槽位；槽位释放来自普通审批等待的监听器。

## 非目标与限制

- 不实现持久化挂起/恢复、跨实例唤醒、可抢占的模型推理、流式部分回复的断点续传或等待队列上限 API。
- 不释放审批人所在的 HTTP 线程（审批 API 本来就不阻塞）；只释放调用 run 的 worker 执行 permit。
- 不改变写工具必须经 `ToolApprovalGate` 返回 APPROVED 才能调用的路径，也不增加自动/条件批准、审批理由或多级审批。
- 未重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用）；槽位账本只在进程内存中，不依赖数据库方言，相关测试使用 H2 与真实 Spring worker。

## 验证

- `WorkerSlotsTest`（新增 3 个）：等待释放 permit 后另一 run 可取得；该 run 结束前等待结束会被阻塞，结束后正确重新取得；`maxActiveRuns` 包含等待 run、重复 `finish` 幂等、中断 `acquire` 后不泄漏/不重复释放。
- `ApprovalWaitReleasesWorkerSlotTest`（新增 1 个，真实 Spring Boot + JDBC H2 + 后台 `RunWorker`，`concurrency=1`、`max-active-runs=2`）：run1 停在 PENDING 审批时，run2 完成；run1 仍 RUNNING；批准后 run1 恢复并成功；随后 run3 仍能执行，证明 permit 未泄漏。
- 全量 `mvn test`：**219 个测试，215 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收用例因未配置环境跳过）；基线 v0.28 为 215 个测试。没有数据库迁移，schema 版本保持 5。
