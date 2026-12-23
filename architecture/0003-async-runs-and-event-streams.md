# ADR 0003：异步运行、SSE 事件流、取消与幂等

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0002](0002-persistence-and-run-state.md)

> v0.4 补充：RUNNING 已增加 worker 租约、心跳与过期回收，见 [ADR 0004](0004-run-leases-and-recovery.md)。下文“仍未解决”保留为 v0.3 当时状态；当前失联 run 会失败而不会自动重跑。

## 背景

v0.2 的 `POST /sessions/{id}/runs` 在 HTTP 线程内等待运行时完成。即使事件已经带序号，客户端也只能在请求返回后查询，模型或工具一旦较慢就会占住连接，也没有办法取消或安全重试。本轮把运行生命周期与交互连接分开。

## 决策

### 1. 启动只入队，worker 异步领取

`RunService.start` 只校验归属与消息、写入 `QUEUED` run 和 `run.queued` 事件，然后返回 run 快照。服务端 `RunWorker`：

- 在 `ApplicationReadyEvent` 后启动单线程调度器；
- 定期查询最早的排队 run；
- 通过 `markRunning` 的条件更新领取；
- 将领取成功的 run 交给有并发上限的执行线程池；
- 每个线程调用 `RunService.executeClaimed`，失败时记录错误并释放并发许可。

领取由 `WHERE status='QUEUED'` 的条件更新和 version 递增保证唯一，多个服务实例同时轮询也只有一个能执行。worker 不保存任务在内存队列中，因此重启后 `QUEUED` 的 run 会再次被领取。

**仍未解决：** 进程在 `RUNNING` 阶段崩溃后，run 没有租约和心跳可以判断执行者是否存活，不会自动重试。需要下一轮增加 lease/owner/heartbeat 与重试策略，不能在多实例下贸然把“超时的 RUNNING”全部标记失败。

### 2. 事件流以数据库为源，SSE 只负责传输

`GET /v1/runs/{runId}/events/stream` 返回 `text/event-stream`。服务端由专用线程泵：

1. 读取当前 run 快照；
2. 查询 `sequence > cursor` 的事件并发送；
3. 若 run 已终态则关闭连接；
4. 否则短暂等待后重复。

顺序必须“先读状态、再读事件”：状态迁移与事件提交在同一事务内，因此看到终态时，该终态对应的事件已经可读。反过来先读事件再读状态会漏掉恰好在这两步之间提交的终态事件。

SSE 事件：

- 以 `sequence` 作为 `id`，用于断线后 `Last-Event-ID` 回放；
- 默认使用 SSE 的 `message` 事件，`data` 是完整的公共 `RunEvent` JSON；
- 先发送注释 `: connected` 以确认连接；
- 查询参数 `after` 可显式指定起始游标，优先于 `Last-Event-ID`；
- 只发给已经通过 token 归属校验的主体；连接期间每一轮仍通过 `requireOwned` 复查。

实现采用有界间隔的数据库轮询（默认 100ms），先保证正确且不依赖进程内发布订阅；之后可换 PostgreSQL NOTIFY、Redis 或消息队列，但公共事件 ID、顺序和 JSON 结构不能改变。当前每个 SSE 连接占一个阻塞线程，生产前需要并发上限和背压。

### 3. 取消是协作式的状态迁移

`POST /v1/runs/{runId}/cancel` 允许 `QUEUED` 或 `RUNNING` 转为 `CANCELLED`，并写入 `run.cancelled`：

- 已取消再次取消返回原 run，不重复写事件；
- 已成功/失败的 run 返回 `409 conflict`；
- 对不属于主体的 run 仍返回 `404`。

worker 开始执行前会再次读取 run 状态，若已经被取消则不调用 runtime。运行中取消通过下一次 `appendMessageDelta` 的条件更新冲突被感知，随后停止订阅并返回取消后的 run。**如果模型调用尚未产出第一个 token 或阻塞在外部请求中，取消不会立刻中断该调用**；取消 API 保证状态和事件不再继续写，不保证底层调用立即停止。真正中断需要运行时适配器提供可取消句柄/AbortSignal，属于下一轮。

### 4. 幂等键限制在单会话内

启动 run 可带 `Idempotency-Key`（1–128 个字符，字符集 `[A-Za-z0-9._:-]`）。数据库用 `(session_id, idempotency_key)` 唯一约束：

- 首次创建返回 `202 Accepted`；
- 同 key、同消息重复提交返回原 run 和 `200 OK`，不新增 run/事件；
- 同 key、不同消息返回 `409 conflict`；
- 并发重复提交由唯一约束裁决，输掉的事务连同它插入的 run/event 一起回滚，再读取获胜的 run 返回。

未带 key 的客户端重试仍可能创建重复 run；宿主应自行生成稳定的幂等键。撤销/过期 idempotency 记录、跨会话去重和请求体哈希当前不做。

### 5. 状态更新兼容 SQLite、H2、PostgreSQL

SQLite 不支持 `SELECT ... FOR UPDATE`。v0.3 把迁移改为先执行带条件的状态更新并递增 version：

- `markRunning`: `QUEUED → RUNNING`；
- `appendMessageDelta`: 仅在 `RUNNING` 时取得写锁并累加 version；
- `terminal`: `RUNNING → SUCCEEDED/FAILED`；
- `cancel`: `QUEUED/RUNNING → CANCELLED`。

只有条件更新影响 1 行时，才在同一事务里读取更新后的 run、追加事件；否则不存在→404，状态不匹配→409，不写事件。存储时间统一为 UTC epoch 毫秒，JSON 响应仍是 ISO-8601 Instant。

本地默认数据库由 H2 文件改为 **SQLite**：当前环境下 H2 2.1.214 的文件数据库在同一/新 JVM 重新打开时进入只读，导致 worker 无法处理重启后的队列。SQLite 已实测跨 JVM 重启后仍可读写。H2 保留为测试用内存数据库；生产目标仍为 PostgreSQL。

## 验证

- 全量 `mvn test`：37 tests，0 failures，0 errors。
- 核心：启动只入队、worker 领取、取消前置检查、幂等回放/冲突、事件尾部查询。
- JDBC（H2 内存）：状态迁移、并发终结、并发同 key 启动仅创建一个 run、取消与事件。
- API：异步启动返回 202、后台完成、SSE 回放并关闭、跨用户读取或取消被拒。
- 未启动 worker 的服务：可确定性验证排队取消、取消幂等、SSE 终态关闭。
- 重启：SQLite 文件数据库关闭后重新启动，已完成的会话/运行/事件仍可读；重启前 `QUEUED` 的 run 被新进程的 worker 领取并成功完成。

## 明确不在本轮

- 不引入真实 AgentScope 或模型调用；运行时仍是 Echo。
- 不做 RUNNING 租约、心跳、自动重试、死信或管理取消。
- 不做审批/人工介入事件、工具调用存储与前端组件。
- 不把 SQLite 当生产数据库，不声称已通过 PostgreSQL 实测。
- 不做真实 token 流量的批量写入优化；当前每 delta 一次事务。
