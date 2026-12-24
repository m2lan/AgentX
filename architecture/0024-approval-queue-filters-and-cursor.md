# ADR 0024：待审批队列过滤与 keyset 游标分页

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0017](0017-independent-approver-role-and-four-eyes.md)、[ADR 0018](0018-approver-pending-queue.md)、[ADR 0022](0022-audit-query-filters-and-cursor.md)

## 背景

v0.16 的 `GET /v1/approvals/pending` 只给审批人一个按最旧优先、最多 200 条的跨 run 队列。审批量增大后，审批人不能只查看指定工具或指定请求人的待办，也无法翻到 200 条之后。审批决定会让记录离开队列，所以 offset 翻页会因并发决定而重复或漏项；任何新参数也不能放宽“只含其他用户、RUNNING run、PENDING”或 token 作用域的固定语义。

## 决策

### 1. 在同一接口上追加收窄过滤

`GET /v1/approvals/pending` 继续只对带 `approver` 角色的主体开放，tenant/workspace/agent 仍只来自 token；仍排除审批人自己的 run，仍只返回 `status=PENDING` 且 run 为 `RUNNING` 的审批。新增可选查询参数：

- `toolName`：精确匹配工具名，1–128 字符。
- `externalUserId`：精确匹配**请求所属用户**（run owner），不是审批人，1–128 字符。
- `cursor`：上一页响应头的不透明游标。
- `limit`：保持默认 50、范围 1–200。

空字符串或超长过滤值、非法游标、越界 `limit` 返回 `400 invalid_request`，错误文案不回显提交值。过滤仅在原有队列内继续收窄，不能替代或改变作用域、own-run 排除、RUNNING/PENDING 条件。`ToolApprovalView` 字段与 `arguments` 的可见性规则不变（调用者必须已是 `approver`）。

### 2. 稳定全序与 keyset 游标

队列排序固定为 `a.created_at ASC, a.approval_id ASC`。`approval_id` 是主键，因此这两列构成全序，不依赖数据库物理顺序。游标编码上一页最后一条的 `(createdAt, approvalId)`：`v1:<epochMillis>:<approvalId>` 经无填充的 URL-safe Base64 得到不透明值；服务端严格校验版本、时间和 approvalId 字符集，非法值返回 `400`。

JDBC 在原有绑定 scope 与排除条件的 SQL 上追加参数化的 keyset 条件：

```sql
(a.created_at > ? OR (a.created_at = ? AND a.approval_id > ?))
```

并继续按同一全序读取。`ToolApprovalService` 向 store 请求 `limit + 1` 行：拿满额外一行时只返回前 `limit` 条，并用最后一条返回项的排序键生成下一页游标；否则返回全部且游标为空。游标只是位置标记，不是授权凭证；被篡改也只能在原有角色与作用域范围内继续翻阅，所有过滤/排除/状态条件仍会重新应用。

### 3. 兼容响应体，游标放响应头

响应体仍是 `ToolApprovalView[]`，不改变旧客户端。还有更多待办时设置 `X-AgentX-Approval-Next-Cursor` 响应头，最后一页不返回该头。CORS（v0.19–v0.20）只额外暴露这个新响应头和既有审计游标头，仍不使用 `*`、不开放管理员密钥或 credentials。

### 4. 分层与没有 schema 变更

- `agentx-core` 新增 `PendingApprovalQuery`（请求字段）、`PendingApprovalCursor`（编解码与排序键）、`PendingApprovalPage`；`ToolApprovalService.pendingForApprover(Principal, PendingApprovalQuery)` 负责角色、limit、过滤和游标校验，旧的 `pendingForApprover(Principal, Integer)` 保留为首页便捷入口（内部委托新方法）。
- `ToolApprovalStore.findPendingForApprover` 增加 `toolName`、`externalUserId`、`after` 参数；JDBC 实现使用动态参数化 SQL 与 `LIMIT`，过滤和游标都在原 JOIN 查询内完成。
- `agentx-server` 的 `ApprovalController` 只解析请求参数、调用服务、映射 `ToolApprovalView` 并设置响应头；`WebCorsConfiguration` 暴露新游标头。
- 不需要新表、列、迁移或索引；schema 版本保持 5。没有改动审批状态迁移、审批事件语义或四眼决定规则。

## 非目标与限制

- 不提供推送/长轮询、批量/条件批准、审批原因或评论、审批人目录；决定仍走 run 级 approve/reject 并由 `ApprovalAccessPolicy` 再次校验四眼。
- 不提供 offset 翻页、客户端自选排序、模糊搜索或跨作用域查询；不改变 `arguments` 只对 approver 可读的规则。
- 不重新运行 PostgreSQL 实库验收（本机 Docker 引擎不可用）；新过滤与 keyset SQL 由 H2 测试覆盖，仅使用与现有队列相同的普通 SQL。

## 验证

- `PendingApprovalCursorTest`（新增 2 个）：`(createdAt, approvalId)` 编码往返；非法 base64、错误版本、空值、非法 approvalId 拒绝。
- `ToolApprovalServiceTest` 增至 6 个：新增用例覆盖两个用户/多条同 `created_at` 审批的 `(created_at, approval_id)` 全序、limit+1 探测、首页/下一页不重复不遗漏、`toolName`/`externalUserId`/组合过滤、跨租户不可见、无 `approver` 角色 403 与全部非法查询 400。
- `ApprovalFourEyesApiTest` 增至 2 个：真实 Spring HTTP + H2 下队列分页游标、`limit` 截断、过滤/跨租户隔离、非 approver 403、非法 cursor/过滤/limit 400，并确认 `arguments` 仍只出现在 approver 的响应中。
- `CorsApiTest`（原用例扩展）：白名单 origin 的响应只暴露 `X-AgentX-Audit-Next-Cursor` 与 `X-AgentX-Approval-Next-Cursor` 两个游标头，不暴露 `Authorization` 或 `*`。
- 全量：**173 个测试，169 通过 / 0 failures / 0 errors / 4 skipped**；无数据库迁移，schema 版本保持 5。
