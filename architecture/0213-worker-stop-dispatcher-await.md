# ADR 0213：RunWorker.stop 等待 dispatcher 终止

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0029](0029-approval-wait-releases-worker-slot.md)

## 背景

多次 PostgreSQL 全量验收（v0.208 端口 55516、v0.212 端口 55520）都在既有 `PersistenceRestartTest` 出现同一间歇性失败：JUnit `@TempDir` 删除 `agentx-queue.db` 时文件仍被占用（Windows `另一个程序正在使用此文件`），并非断言/业务失败。调查 `RunWorker.stop()` 发现它只 `dispatcher.shutdownNow()` 并等待 `executors`，没有等待 dispatcher 线程终止；该线程使用 20ms `scheduleWithFixedDelay` 轮询并持有 SQLite 连接，可能继续访问而此时 Spring 正关闭数据源，导致文件句柄晚释放。

## 决策

- `RunWorker.stop()` 在 `dispatcher.shutdownNow()`、`executors.shutdown()` 后，先 `dispatcher.awaitTermination(5, TimeUnit.SECONDS)`；如超时再次 `dispatcher.shutdownNow()`；然后保持原有 `executors.awaitTermination(5, TimeUnit.SECONDS)` 与超时 shutdownNow。`InterruptedException` 路径保持重新设置中断并 `executors.shutdownNow()`，不吞中断。
- 仅关闭顺序/等待改动；不改变 worker 轮询、租约 fencing、执行并发、停取消语义、API、schema、事件。
- 既有 `PersistenceRestartTest` 作为回归验证；连续两次 PostgreSQL 全量验收通过（端口 55522/55523）。若不等待 dispatcher，Windows 下临时 SQLite cleanup 偶发失败已在这个工作区复现两次。

## 验证

- 默认 Maven **328 run / 324 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0213.log`）；无 SDK 改动，Node/tsc 沿用 v0.207 **23/23**/0。
- 真实 PostgreSQL 16 两轮：`verify-postgres.ps1 -HostPort 55522` 与 `-HostPort 55523` 均 **328/328 全绿**、`PostgreSQL acceptance passed`、容器清理；日志 `target/postgres-acceptance-v0213.log`、`target/postgres-acceptance-v0213-rerun.log`。
