# ADR 0018：审批人跨 run 待审批队列

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0011](0011-write-tool-approvals.md)、[ADR 0017](0017-independent-approver-role-and-four-eyes.md)

## 背景

ADR 0017 增加了宿主签发的 `approver` 角色和同作用域的审批权限，但审批人仍需要宿主在带外提供 `runId` 才能调用 `GET /v1/runs/{runId}/approvals`。独立审批人没有一种由平台提供的发现待办的方式，四眼审批在实际接入时缺少入口。

本轮增加只读的跨 run 待审批队列，让同一作用域的审批人可以直接看到需要自己处理的请求；不改变审批状态机、参数保留期或公共事件。

## 决策

### 1. `GET /v1/approvals/pending?limit=50`

- 需要 embed bearer token，且 `Principal.roles()` 必须含 `approver`；否则 `403 forbidden`（`The approver role is required`）。token 无效/过期仍为 `401`。
- 结果严格按 token 主体的 `tenantId`、`workspaceId`、`agentId` 过滤，不读取请求参数中的 scope。其他作用域的同名 run 不会出现。
- 只返回 `status=PENDING` 且对应 run 为 `RUNNING` 的审批；已批准、已拒绝、cancelled、expired、executed、failed 以及非 running run 的残留 PENDING 都不在队列中（这些残留由 run 级 `GET /runs/{runId}/approvals` 的既有规范化逻辑处理）。
- 永远排除 `run.external_user_id = principal.externalUserId()` 的请求：队列是“待我作为独立审批人处理的别人的请求”。owner 查看自己的审批仍走 run 级接口。
- 按 `created_at, approval_id` 升序（oldest first），`limit` 可选，默认 50，范围 1–200；越界返回 `400 invalid_request`。没有游标/翻页、总数或实时推送；审批人可重复轮询并逐条决定。
- 返回 `ToolApprovalView[]`，与 run 级列表同结构，包含 `arguments`（审批人需要看参数才能决定）。只有已认证的 `approver` 主体可以看到这些参数；参数不会出现在 run 公共事件中，仍按既有 24h 保留期脱敏终态参数。

### 2. 数据访问

`ToolApprovalStore` 增加 `findPendingForApprover(tenantId, workspaceId, agentId, excludeExternalUserId, limit)`。JDBC 实现用一次只读查询连接 `agentx_tool_approval` 与 `agentx_run`：

```sql
SELECT a.*
FROM agentx_tool_approval a
JOIN agentx_run r ON r.run_id = a.run_id
WHERE a.status = 'PENDING'
  AND r.status = 'RUNNING'
  AND r.tenant_id = ?
  AND r.workspace_id = ?
  AND r.agent_id = ?
  AND r.external_user_id <> ?
ORDER BY a.created_at, a.approval_id
LIMIT ?
```

没有新增表、列或迁移；`idx_agentx_tool_approval_run` 和 run 的 owner 索引沿用。`ToolApprovalService.pendingForApprover` 先检查 `approver` 角色和 limit 再调用 store，Controller 只做认证与视图转换。

### 3. 与审批决定的关系

- 队列中的每个 `approvalId` 仍需通过 `POST /v1/runs/{runId}/approvals/{approvalId}/approve|reject` 决定；决定接口继续执行 ADR 0017 的 `ApprovalAccessPolicy`（包括四眼模式下 owner 不能自批、同作用域 approver 必须不是 owner）。
- 队列是发现入口，不是批准权限的替代：读到队列不改变 `mayDecide`；并发决定/取消仍由既有条件状态迁移、`409`/幂等逻辑和租约约束处理。
- 本次不提供 `approval.requested` 的额外 fan-out，也不暴露未授权者的审批参数；审批人需要轮询队列或由宿主通知。

## 非目标与限制

- 没有分页游标、排序参数、按工具/用户/时间过滤、批量批准、认领锁或“已读”状态；按 oldest first 返回前 `limit` 条（默认 50），积压超过 limit 时需要处理后再次轮询。
- 没有后台推送；队列不保证实时性。
- 不是双人/多级审批，也不要求两个 approver 依次批准；仍是 ADR 0017 的“发起人 ≠ 批准人”。
- 队列只对 `approver` 角色开放，其他角色不授予任何可见性；角色仍只能通过宿主管理员签发 token。

## 验证

- `ApprovalFourEyesApiTest`（同一个 Spring HTTP 场景扩展）：
  - 无 `approver` 角色的 owner、同作用域普通用户访问队列返回 `403`；
  - 同作用域 `bob` approver 的队列包含 alice 的待审批（含 `arguments`），不包含 bob 自己 run 的待审批；
  - 不同 agent/tenant 的 approver 的队列不包含 alice 的审批；
  - `limit=0`/`limit=201` 返回 `400`；
  - bob 批准后 alice 的审批从队列消失；bob 仍因四眼规则不能批准自己的 run（`403`）。
- `ToolApprovalServiceTest`（JDBC/H2，新增 1 个）：队列按 created_at 排序、只含其他用户且仍在 RUNNING 的 PENDING 审批、`limit=1` 截断、无 `approver` 角色 `403`、limit 越界 `400`。
