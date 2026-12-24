# ADR 0014：审批公开事件与参数保留期脱敏

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0002](0002-persistence-and-run-state.md)、[ADR 0010](0010-versioned-schema-migrations.md)、[ADR 0011](0011-write-tool-approvals.md)

## 背景

ADR 0011 留下了两个明确的运维/体验缺口：

1. 没有审批专用事件。客户端在 `tool.call.started` 之后只能靠轮询 `GET .../approvals` 发现 `PENDING`，也不知道何时因为取消/过期而释放。
2. `arguments_json` 明文长期保存在 `agentx_tool_approval` 中，没有保留期清理，扩大敏感业务数据的暴露面。

同时审查发现两个 JDBC 并发隐患（在本轮真实 PostgreSQL 验收中一并解决）：

- `JdbcToolApprovalStore.createPending` 原先在**事务外**执行单条 `INSERT ... SELECT ... WHERE run RUNNING`，未先锁 run 行：若并发 `cancel` 在快照后提交，PENDING 记录可能在 `cancel` 的批量取消之后才插入，遗留到已取消的 run 上。
- 审批状态变更原先不走 `TransactionTemplate`，若直接在其中追加事件而不加锁 run 行，会与 worker 的 delta 写入竞争 `MAX(sequence)+1`。

## 决策

### 1. 两个公开事件，只含 4 个安全字段

在 `RunEventTypes` 中新增：

- `approval.requested`：PENDING 审批成功创建时写入，`data` 为 `{"approvalId", "toolCallId", "toolName", "status": "pending"}`。
- `approval.decided`：PENDING 实际迁出到 `APPROVED`、`REJECTED`、`EXPIRED`、`CANCELLED` 之一时写入，`data` 同上，`status` 为对应小写值。

明确不包含的参数/细节：

- **永不包含 `arguments`、`decidedBy` 或错误细节**；`text` 和 `error` 列均为 `NULL`。
- `APPROVED -> EXECUTED | FAILED` 的完成结果**不重复发审批事件**，由既有 `tool.call.completed` / `tool.call.failed` 表达。
- 幂等重复决定（如重复 approve）和未命中条件的状态更新（`updated == 0`）**不产生重复事件**。run 终结导致 PENDING 被取消时，每个被迁移的审批各产生**一条** `approval.decided`（`status=cancelled`），与 `run.cancelled`/`run.failed`/`run.completed` 同一事务提交。

客户端推荐流程变为：SSE 收到 `approval.requested` → 调 `GET /v1/runs/{runId}/approvals` 查看参数 → approve/reject → SSE 收到 `approval.decided`。SSE 仍需 owner 的 bearer token 访问，陌生人订阅流/读事件/读审批依然 404。

### 2. 统一 run 行优先加锁与事务内写事件

新增包内共享助手 `JdbcRunEvents` 统一 `sequence = MAX(sequence)+1` 计算和事件插入；`JdbcRunStore` 与 `JdbcToolApprovalStore` 共用同一 `TransactionTemplate`（`PlatformConfiguration` 注入同一 `PlatformTransactionManager`），严格遵循**先锁 `agentx_run` 行、再写 `agentx_tool_approval`** 的固定加锁顺序（与 `JdbcRunStore.cancel`/`terminalTransition` 一致，避免 AB-BA 死锁）：

- `createPending`：在事务内先执行 `UPDATE agentx_run SET version = version + 1 WHERE run_id=? AND status='RUNNING' AND lease_expires_at>?`（条件更新即行锁 + 租约检查），命中 1 行后插入 PENDING 并写 `approval.requested`。run 行锁持有到提交，因此并发的 `cancel` 只能排队到我们提交之后——而它的 `cancelPendingApprovals` 随后必能看到并取消这条 PENDING。彻底关闭“取消后残留 PENDING”的窗口。
- `decide`/`expire`/`cancel`：在事务内先按 approvalId 查得 `run_id` 并 `UPDATE agentx_run SET version = version + 1 WHERE run_id=?` 锁住 run 行（串行化事件序号），再执行原有的条件 UPDATE（`decide` 保留 `EXISTS run RUNNING 且租约有效` 条件）；只有 `updated == 1` 才写 `approval.decided`。
- `JdbcRunStore.cancelPendingApprovals`：调用方均已持有 run 行锁；先 SELECT 当前 PENDING 行，再做批量 `CANCELLED` 更新，最后为每个被迁移的行追加 `approval.decided(cancelled)`。全程不依赖 `SELECT ... FOR UPDATE`，SQLite/H2/PostgreSQL 通用。

### 3. 参数保留期原地脱敏（保留审计行）

`ToolApprovalStore` 新增 `redactTerminalArgumentsBefore(Instant cutoff)`，`ToolApprovalService` 暴露同名方法：

```sql
UPDATE agentx_tool_approval
SET arguments_json = '{}'
WHERE status IN ('REJECTED','CANCELLED','EXPIRED','EXECUTED','FAILED')
  AND COALESCE(completed_at, decided_at, created_at) < ?
  AND arguments_json <> '{}'
```

- **PENDING 与 APPROVED 永不脱敏**：前者等人决策，后者写调用可能尚未开始或正在执行，参数仍被需要。
- 只清空参数，保留审批 ID、runId、toolName、状态、决定人、时间戳等审计字段；脱敏行满足终态时间早于 cutoff（`EXECUTED/FAILED` 看 `completed_at`，其余看 `decided_at`）。重复执行返回 0，幂等。

`agentx-server` 新增 `ApprovalRetentionWorker`（独立 daemon 单线程 `ScheduledExecutorService`，`ApplicationReadyEvent` 启动、`@PreDestroy` 停止，风格与 `RunWorker` 一致）：

| 配置 | 环境变量 | 默认 | 说明 |
|---|---|---|---|
| `agentx.approval.retention-enabled` | `AGENTX_APPROVAL_RETENTION_ENABLED` | `true` | `false` 关闭后台定时清理 |
| `agentx.approval.retention-ms` | `AGENTX_APPROVAL_RETENTION_MS` | `86400000`（24h） | 终态后参数保留时长，必须 > 0 |
| `agentx.approval.retention-check-interval-ms` | `AGENTX_APPROVAL_RETENTION_CHECK_INTERVAL_MS` | `60000` | 扫描间隔，最小 1000ms |

脱敏后 `GET .../approvals` 对该记录返回 `"arguments": {}`，属于 `/v1` 内的兼容语义演进（字段类型不变）。

## 已知边界

- 脱敏不删除数据库 WAL/备份中的历史值；有更强合规要求的部署方仍需配合数据库级加密与备份生命周期管理。
- 审批仍是 run owner 自确认、阻塞式占用 worker 槽位；独立审批人/四眼角色和释放槽位的挂起恢复留待后续凭据与权限阶段。

## 验证

- `ApprovalEventAndRetentionTest`（3 个，H2）：完整生命周期只产生预期 8 个 `approval.*` 事件且幂等操作不重复写事件，4 个字段白名单与序号连续性、参数零泄漏；保留期只脱敏 3 条过期终态记录且第二次返回 0，PENDING/APPROVED/近期终态原样保留、审计行数不变；25 轮并发 `createPending` vs `cancel` 后已取消 run 上无 PENDING 且 `approval.decided` 数量与审批数一致。
- `ToolApprovalApiTest` 扩展：HTTP `/events` 返回审批事件且不含参数、非 owner 读事件 404、手动触发保留期清理后 API 返回 `"arguments":{}`。
- PostgreSQL 16 实测（`PostgresJdbcAcceptanceTest` 40 轮 `createPending` 与 `cancel` 竞争）：无一条 PENDING 残留在已取消 run 上；并发 200 个 delta/工具事件 + 10 个审批事件序号严格连续。
