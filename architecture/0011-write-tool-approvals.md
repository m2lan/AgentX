# ADR 0011：写工具审批与人工确认

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0006](0006-read-only-tools.md)、[ADR 0009](0009-model-usage-and-token-budget.md)、[ADR 0010](0010-versioned-schema-migrations.md)

## 背景

平台已有只读工具和 HTTP GET，但“打通系统”还需要写操作。模型提出写入后，授权、确认和实际执行不能由模型决定；同时宿主没有现成的审批服务。本轮先实现最小可用的写工具门禁：模型请求写工具时，平台持久化一条待审批记录，由 run 所属用户明确批准或拒绝，批准后才调用工具。

## 决策

### 1. 写工具与只读工具分离

新增 `WriteTool` / `WriteToolProvider`，与 `ReadOnlyTool` 并列；两者都使用平台 `ToolDescriptor`、`ToolInvocation`、`ToolResult`。`AgentScopeRuntime` 每次 run 同时装载两类 provider 返回的工具，并禁止两类工具重名（不区分大小写之外的情况按名字精确去重）。没有 `WriteToolProvider` 时写工具集为空。

新字段构造器：

```text
AgentScopeRuntime(model, prompt, maxIters, maxRetries,
                  readOnlyProvider, writeProvider, approvalGate)
```

没有写工具时保持旧构造器的安全默认：`WriteToolProvider.none()` 和 `ToolApprovalGate.denyAll()`。宿主 provider 必须按已认证 run 过滤；provider 的权限不替代工具内部资源归属校验。

### 2. 所有写调用都经阻塞式审批门禁

AgentScope 桥接层把 `WriteTool` 包装为 `AgentTool(isReadOnly=false)`。`callAsync` 在 `boundedElastic` 上：

1. 构造平台 `ToolInvocation`；
2. 调用 `ToolApprovalGate.requestApproval(invocation)`，阻塞等待平台决定；
3. 只有返回状态为 `APPROVED` 才调用 `WriteTool.invoke`；
4. 调用结束后通过 `complete(approvalId, success)` 尽力记录 `EXECUTED` / `FAILED`。

审批状态 `REJECTED`、`EXPIRED`、`CANCELLED` 或其他值都不会执行工具；模型收到安全说明（例如 `"Write tool request was rejected by the user."`），工具结果为错误，由模型决定如何回复。审批基础设施异常也阻止调用，只返回固定“approval unavailable”错误，不泄漏原始异常。

写工具异常和只读工具一样只向模型返回 `"Tool execution failed"`；日志只记录工具名、run id 和异常类名。`complete` 失败时仍返回工具的真实结果，避免把可能已发生的写误报为失败而诱发模型重试；调用方需在运维侧核对审批状态。

### 3. 持久化审批与状态机

V4 迁移新增 `agentx_tool_approval`：

```text
approval_id, run_id, tool_call_id, tool_name, arguments_json,
status, created_at, decided_at, decided_by, completed_at, error
```

`status`：`PENDING → APPROVED | REJECTED | EXPIRED | CANCELLED`，`APPROVED → EXECUTED | FAILED`。

- `createPending` 用 `INSERT ... SELECT FROM agentx_run WHERE status='RUNNING' AND lease_expires_at > now`，不在活动 run 之外创建审批；
- `decide` 的条件 UPDATE 同时检查 `status='PENDING'` 和 run 仍为 RUNNING 且租约有效；
- `complete` 只从 `APPROVED` 迁移到 `EXECUTED`/`FAILED`，失败写固定 `Write tool failed`；
- `cancel`/`expire` 只从 `PENDING` 转出，不覆盖竞争中的批准/拒绝；
- **批准通过后不会执行的部分**：`JdbcRunStore` 的取消/终结/过期回收事务同步把该 run 的 PENDING 审批标记 CANCELLED。这是 SQL 层的调度，不替代 PostgreSQL 实库验收。

`arguments_json` 保存该次写工具的参数，供 run 所属用户在审批 API 中判断；它可能含敏感业务数据，必须保护数据库访问并在后续加保留期。参数、批准/拒绝细节不进入公共事件或 SSE。本轮没有审批专用事件：客户端在 `tool.call.started` 后通过查询审批 API 得知 PENDING。

### 4. 审批服务、等待和 TTL

`ToolApprovalService` 实现 `ToolApprovalGate`，依赖 `RunStore`、`ToolApprovalStore` 和 Clock。它生成 `apr_` 前缀 id，创建 PENDING 后用短间隔轮询数据库；等待期间持续检查：

- 行不再 PENDING → 返回当前状态（批准则继续执行）；
- run 不再 RUNNING → 将 PENDING 取消并返回 CANCELLED；
- 超过审批 TTL → 将 PENDING 置为 EXPIRED；
- 线程被中断 → 恢复中断标记并取消审批。

默认值（均可用环境变量覆盖）：

```text
agentx.approval.ttl-ms: 120000              AGENTX_APPROVAL_TTL_MS
agentx.approval.poll-interval-ms: 100       AGENTX_APPROVAL_POLL_INTERVAL_MS
agentx.run.timeout-ms: 300000               AGENTX_RUN_TIMEOUT_MS
```

审批等待会占用一个 worker 并发槽位和 boundedElastic 线程；默认审批 TTL 小于 run 超时。若审批 TTL 大于 run 超时，runtime timeout 会先使 run 失败，service 随即将待审批记录取消。当前没有释放槽位后恢复的持久化 Agent 状态机。

### 5. owner API

新增：

```text
GET  /v1/runs/{runId}/approvals
POST /v1/runs/{runId}/approvals/{approvalId}/approve
POST /v1/runs/{runId}/approvals/{approvalId}/reject
```

只允许通过认证的 run 所属用户访问；其他用户、未知 approval/run 返回 `404`。GET 返回 `ToolApprovalView`（含 arguments、状态、决定人和时间）；approve/reject 无请求体。

- 同一决定的重复请求幂等返回当前 approval；
- 相反决定、已终结审批或 run 已不 RUNNING 返回 `409`；
- 在 run 非 RUNNING 时 `list`/`decide` 会将遗留 PENDING 规范化为 CANCELLED；
- 当前只有同用户确认：没有独立审批角色、四眼原则、批量审批、条件批准或签名。模型不能自行批准，但仍需部署方保护 embed token 不被滥用。

### 6. 取消、竞态与失败语义

- run 取消/失败/租约过期会取消尚未决定的 PENDING 审批；工具线程醒来后不会执行写工具。
- 已经 APPROVED 的调用可能在取消后仍被调度，已经开始的写操作不能被取消/回滚；停止边界是协作式。
- 审批决定与 run 终止通过数据库条件更新竞争，取消与 approve 同时发生时只有一个状态转换成功；仍需以外部业务幂等应对网络重试和进程崩溃。
- 进程在授予审批后、写调用或 `complete` 之间崩溃，可能留下 `APPROVED` 但业务结果未知的记录；平台不自动重试失联 run，也不推断审批结果。
- 没有补偿、写工具幂等键、风险分级、四眼审批、审批通知/SSE、批量批准或审批超时告警。

## 验证

- 9 个新增测试（原 87 个继续通过，共 **96 tests / 0 failures / 0 errors**）：
  - 4 个 JDBC + 服务生命周期：PENDING 阻塞后批准并记录 EXECUTED；拒绝幂等且相反决定 409；TTL 过期/run 取消释放等待者且不执行；取消后不能创建审批；
  - 3 个 AgentScope 写工具桥测试：批准后写工具只调用一次且 `complete(true)`；拒绝不调用写工具并返回安全说明；审批基础设施异常不调用工具、不泄漏异常内容；
  - 1 个 HTTP API 集成测试：owner 可查询并批准；重复批准幂等、反决定 409；陌生人 404；run 取消后 PENDING→CANCELLED，后续审批冲突且 arguments 可见性符合接口。
  - 1 个 Spring 装配测试：`agentx.runtime=agentscope` 时实际注入写工具 provider 列表与 `ToolApprovalGate`，不发起真实模型调用。
- 迁移测试确认全新库包含 `agentx_tool_approval`，当前 schema 版本为 4。

## 已知限制

1. 同用户自确认，无独立审批人权限、审批角色管理、四眼原则、条件批准或签名；审批 API 使用与 run 相同的 embed token。
2. Worker 线程阻塞等待审批并占用并发槽位；没有释放后恢复、审批超时提醒或持久化 Agent 状态机。
3. 只有 U X 的 `WriteTool` 接口和审批门禁；没有内置 HTTP 写连接器、OpenAPI/MCP 写操作或业务写工具。宿主写工具必须自行实现幂等、超时、副作用边界和资源级授权。
4. 没有写操作幂等键、补偿、撤销、审计外部证据、审批策略模板、批量处理或审批结果 SSE 事件；approval arguments 明文保存在数据库，需数据库权限和保留策略。
5. 批准、取消、租约过期和外部写入之间无法达到跨系统 exactly-once；approve 之后崩溃可留下结果未知的 APPROVED/EXECUTED 状态，需人工对账。
6. V4 迁移和审批查询只在 H2 内存与 SQLite 测试验证；PostgreSQL 未实测，迁移仍无回滚/校验和。
