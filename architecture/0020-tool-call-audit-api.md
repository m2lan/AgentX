# ADR 0020：连接器工具调用审计 API

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0006](0006-read-only-tools.md)、[ADR 0017](0017-independent-approver-role-and-four-eyes.md)、[ADR 0019](0019-connector-role-gating-and-run-role-snapshot.md)

## 背景

工具调用的 `started` / `completed` / `failed` 从 v0.6 起就是持久化 run 事件，但只有 run owner 能按 run 读取；没有面向跨 run 审计人员的只读入口。v0.17 的 `roles` 和 `allowed-roles` 让工具可见性可以按角色收窄，接下来需要在不暴露参数、结果或模型文本的前提下，让宿主审计人员看到同作用域内实际发生的工具调用生命周期。

## 决策

### 1. `auditor` 角色与只读接口

`roles` 增加一个内置语义 `auditor`（不是审批角色）：

`GET /v1/audit/tool-calls?limit=100`

- 需要有效 embed bearer token；token 的 `roles` 必须含 `auditor`，否则 `403 forbidden`（`The auditor role is required`）。未认证仍是 `401`。
- 作用域只来自 token：只返回 run 的 tenant、workspace、agent 与 `Principal` 三项相同的 run 的审计记录。其他作用域或未知 run 过滤掉，不返回存在性提示。
- `limit` 可省略，默认 100，范围 1–500；越界返回 `400 invalid_request`。
- 结果按事件的 `occurred_at DESC, sequence DESC, run_id DESC` 排序（最新在前）；只含 `tool.call.started`、`tool.call.completed`、`tool.call.failed` 三种事件。不包含 `approval.*`、`model.usage`、`message.delta`、`run.*`。
- 返回 `ToolCallAuditView[]`，字段固定为：

```json
{
  "runId": "run_...",
  "externalUserId": "alice",
  "toolCallId": "call_...",
  "toolName": "lookup_customer",
  "eventType": "tool.call.started",
  "sequence": 12,
  "occurredAt": "2026-12-24T08:00:00Z"
}
```

**不返回**工具参数、工具结果、事件 error 文案、模型文本、审批参数、`decidedBy` 或任何请求头/token。审计查询不修改事件、不产生审计事件、不消耗审批状态。

### 2. 数据访问与分层

- `agentx-core` 新增只读端口 `AuditStore` 和 `ToolCallAuditService`；服务先校验 `auditor` 角色和 limit，再把 token 的 scope 传给 store。`AUDITOR_ROLE = "auditor"`、`DEFAULT_LIMIT = 100`、`MAX_LIMIT = 500` 是稳定常量。
- `agentx-persistence-jdbc` 新增 `JdbcAuditStore`，一次查询连接 `agentx_run_event` 与 `agentx_run`，限 `e.type IN (...)` 和 `r.tenant_id/workspace_id/agent_id`。`data_json` 用既有 `JdbcRunEvents.readData` 解析 `toolCallId`/`toolName`；缺失时用稳定的 `unknown-call`/`unknown-tool`（与事件写入的归一化一致）。不读取 `text` 或 `error` 列。
- `agentx-protocol` 新增公共 `ToolCallAuditView`；`AuditController` 只做认证、角色服务和视图映射。没有新表、列或迁移，不改变既有公共事件和 `RunView`。

### 3. 与既有权限的关系

- `auditor` 只给审计读取，不给 session/run/events/approval 权限，也不让 auditor 获得连接器工具；反过来 `approver` 不自动获得审计读取。角色必须由宿主管理员后端签发到 embed token（v0.3 的 `roles` claim）。
- auditor 查询包含其作用域内**所有用户**的 run（包括 auditor 自己的），因为审计不是 four-eyes 审批；它不按 owner 过滤。但作用域严格由 token 决定，不能用请求参数改变。
- 审计结果中的 `externalUserId` 是 run 所属用户，属于审计元数据；不含工具调用的业务内容。数据库权限仍控制 `arguments_json` 和事件文本的物理访问。

## 边界与非目标

- 不是通用审计平台：没有登录/管理员操作、审批决定、令牌签发、连接器 HTTP 请求/响应、凭据解析等事件；没有导出、保留期配置、外部 SIEM 投递、分页游标或实时流。
- 只读的是工具调用生命周期事件；没有按工具、用户、时间过滤参数，也没有审计查询自身的审计日志。
- `auditor` 只能通过签名 token 获得；没有角色管理 API、OIDC、审批目录或完整的连接器策略引擎。
- 审计查询不返回 `error` 列或工具结果，即使这些内容对排障有用；需要时由宿主通过更受控的运维通道处理。

## 验证

- `ToolCallAuditServiceTest`（2 个）：无 `auditor` 角色返回 `403`；token scope 原样传给 store；默认 limit 100、请求 limit 生效、0/501 返回 `400`。
- `JdbcPersistenceTest` 新增 1 个：从 run 的 tool started/completed/failed 事件生成 newest-first 审计；只查询 tool 事件，message 事件不出现；`externalUserId`、toolCallId、toolName、eventType 正确；limit 截断；跨 tenant/workspace/agent 返回空；结果字符串不含回复或错误文案。
- `ToolCallAuditApiTest`（1 个）：真实 Spring HTTP + H2 下 `auditor` token 返回 200 且含 runId/toolName/toolCallId/externalUserId/eventType、不含 arguments；limit=1 截断；`limit=0/501` 返回 400；无 `auditor` 的 owner token 返回 403；另一 tenant 的 auditor 看不到该 run。
- 全量：**155 个测试，151 通过 / 0 失败 / 4 skipped**。本次不新增迁移；PostgreSQL 实库验收未重跑（Docker 引擎不可用）。
