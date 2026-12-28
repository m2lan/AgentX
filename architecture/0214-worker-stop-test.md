# ADR 0214：RunWorker stop 等待 dispatcher 的确定性测试

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0213](0213-worker-stop-dispatcher-await.md)

## 背景

v0.213 修复 `RunWorker.stop` 未等待 dispatcher 终止；现有 `PersistenceRestartTest` 是集成回归但在 Windows 上原本是间歇性文件占用问题，需要直接锁定关闭顺序。

## 决策

- 新增 `RunWorkerStopTest`（`com.agentx.platform.server.worker`）：
  - 用 `java.lang.reflect.Proxy` 包装 `InMemoryRunStore`，拦截 `failExpiredRuns`：进入时 countDown `entered`，然后在最多 2s 内循环 `release.await(50ms)` 并捕获忽略 `InterruptedException`，模拟使用 SQLite/不可中断的进行中 poll；其他方法委托真实 store。
  - 用真实 `SessionService`/`InMemorySessionRepository`、空 Flux `AgentRuntime`、`Clock.systemUTC()` 构造 `RunService`；创建 `RunWorker(slots=new WorkerSlots(1,1), poll=20ms, lease=1000ms)`。
  - `worker.onReady()` 后断言 2s 内 entered；在另一线程提交 `worker::stop`；sleep 150ms 断言 `stopped.isDone()` 为 false（stop 必须等待轮询）；release 后 `get(6s)` 成功完成。finally release + stopper.shutdownNow。
- 无 Mockito 依赖引入，无生产/API/schema/事件改动；测试新增 1 个 JUnit 方法使默认 Maven 计数 328→**329**。

## 验证

- 默认 Maven **329 run / 325 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0214.log`）；Node/tsc 沿用 v0.207 **23/23**、tsc 0。
- 真实 PostgreSQL 16 实库 `verify-postgres.ps1 -HostPort 55524` 全量 **329/329**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0214.log`。
