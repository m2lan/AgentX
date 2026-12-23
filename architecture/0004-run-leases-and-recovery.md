# ADR 0004：运行租约、心跳与失联恢复

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0003](0003-async-runs-and-event-streams.md)

## 背景

v0.3 已把 run 放入数据库并由 worker 异步领取，但 `RUNNING` 没有归属和存活信息。worker 进程崩溃后，run 会永久停在 `RUNNING`；进程暂停或恢复后，旧 worker 还可能继续写入。需要在不重放潜在副作用的前提下判定执行者失联并封闭写入。

## 决策

### 1. 租约保存在 run 行，worker 明确归属

`agentx_run` 增加：

- `lease_owner`：领取该 run 的 worker 实例 ID；
- `lease_expires_at`：UTC epoch 毫秒；
- `attempts`：被领取次数，当前只入库，不对外暴露。

`markRunning` 只在 `QUEUED` 时写入 owner、到期时间、attempts+1。worker ID 在进程启动时生成，包含随机部分；默认租约 30 秒、轮询 200ms。构造时要求 lease TTL 至少为三个轮询间隔，防止配置成刚领取就过期。

### 2. 每次 worker 写入都验证租约

`appendMessageDelta`、`succeed`、`fail` 的条件都同时包含：

```text
run_id = ? AND status = 'RUNNING' AND lease_owner = ? AND lease_expires_at > eventTime
```

成功匹配后，在同一事务内递增 version 并追加事件；version 递增同时作为行写锁。旧 worker 或失去租约的 worker 影响 0 行，不能写 delta、终态或事件。用户取消仍可无条件将 `QUEUED`/`RUNNING` 转为 `CANCELLED`，并清除租约。

### 3. 心跳由 worker 调度器续租

worker 维护活跃 run 集合。每次轮询先：

1. 回收已过期的 `RUNNING`；
2. 为仍在执行的活跃 run 续租为 `now + leaseTtl`；
3. 在还有并发槽位时领取 `QUEUED` run。

续租要求当前状态为 `RUNNING`、owner 相同且尚未过期。续租失败会移出活跃集合并记录日志；执行线程下一次写入将因租约条件失败。调度线程独立于执行线程，所以一个长时间运行的模型调用不会阻塞其他 run 的续租与回收。活跃 run 数量受 worker 并发许可限制。

### 4. 过期租约转为 FAILED，而不是自动重跑

`failExpiredRuns` 找出 `RUNNING` 且租约已过期的 run，条件更新为 `FAILED`、保留已有部分回复、写入 `error="Run lease expired before completion"` 并追加 `run.failed`。多个 worker 同时回收也只有一个成功，事件不重复。

**不自动重跑**是重要决定：Agent 可能已经调用过写工具或产生其他副作用。没有幂等的业务补偿和明确重试协议时，重启模型循环可能造成重复单据、重复消息等事故。租约过期只能证明“执行者不再持有执行权”，不能证明“业务动作没有发生”。

若后续需要自动重试，至少要先有工具调用的幂等键、副作用分级、只读/可逆动作限制和显式重试策略；不能只把状态改回 `QUEUED`。

### 5. 与取消和 SSE 的交互

- worker 在开始执行前读取最新状态；已取消则直接返回，不调用 runtime。
- 运行中被取消时，下一次写 delta 条件失败，worker 停止消费并返回已取消的 run。
- 租约过期后 SSE 收到 `run.failed` 并正常结束；不会无限等待。
- 连接 SSE 不续租，也不改变 run 状态。
- 任务结束（成功、失败、取消，或写失败退出）时 worker 从活跃集合移除并释放并发许可。

## 验证

- 核心/InMemory：其他 worker 不能续租或写；续租后的 owner 可继续写；过期后写入被拒绝，回收只失败一次。
- JDBC（H2 内存）：租约 owner 与 expiry 条件、续租、重复回收无重复事件、并发终结仍有唯一赢家。
- 服务重启（SQLite）：租约已过期的 RUNNING run 在新进程被清理为 FAILED，并存在 `run.failed`。
- 心跳：使用 300ms 租约、60ms 每块输出，执行约两秒的 Echo 运行仍成功完成，证明调度器会持续续租。
- 全量 `mvn test`：43 tests，0 failures，0 errors。

## 仍有限制

1. **时钟依赖**：租约时间由各应用实例的 `Clock` 产生。多实例需 NTP/时钟同步；更可靠的方案是使用数据库时间或集中租约服务。
2. **崩溃后只失败、不恢复执行**：需要显式重试 API 和副作用幂等设计。
3. **底层运行时未必立即停止**：写权限被 fencing，但一个不产出事件的阻塞调用仍可能继续占用线程；需要可取消的运行时句柄。
4. **每个 delta 一次事务**，以及 SSE 按 100ms 轮询数据库；吞吐优化仍待做。
5. **没有租约续期失败后的退避、告警或死信队列**；后续要做计数指标和运营告警。
6. **仍无版本化迁移**：新增列依赖新库；已有本地数据库要先重建，生产 PostgreSQL 上线前必须补迁移体系。
