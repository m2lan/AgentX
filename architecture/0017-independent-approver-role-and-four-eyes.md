# ADR 0017：独立审批人角色与可选四眼审批

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0011](0011-write-tool-approvals.md)、[ADR 0014](0014-approval-events-and-argument-retention.md)、[ADR 0016](0016-embed-token-signing-key-rotation.md)

> v0.17 更新：其他角色现在可通过 HTTP 连接器的 `allowed-roles` 收窄工具可见性（见 [ADR 0019](0019-connector-role-gating-and-run-role-snapshot.md)）；本文的 `approver` 审批语义不变。

## 背景

从 v0.11 起，写工具审批只能由 run 所属用户（run owner）在 embed token 主体内确认。这能阻止模型自行批准，但不是四眼原则：发起请求的人自己就能批准。v0.14 已有 embed token 的签名 key ring 和 `Principal` 主体解析，但没有可以让宿主颁发“审批人”身份的声明。

本轮加入最小的独立审批人能力：宿主可以用管理员密钥为某个主体签发带 `approver` 角色的短时 embed token；同 tenant/workspace/agent 的独立审批人可以查看并决定该作用域内他人 run 的写审批。全局开关 `agentx.approval.require-independent-approver` 可禁止 run owner 自批。这里的“四眼”只指**发起人与批准人不是同一个用户**，不是要求两名审批人依次批准。

## 决策

### 1. 角色是签名 token 的声明，不是请求参数

- `CreateEmbedTokenRequest` 增加可选 `roles: string[]`，只有持有管理员密钥的宿主后端可以填；浏览器不能直接签发或扩展 token 角色。
- `EmbedTokenService.issue(..., roles)` 对角色做归一化：最多 16 个、去掉重复、按名字排序；角色名必须匹配 `[A-Za-z][A-Za-z0-9_.:-]{0,63}`。非法角色在签发时返回 `400 invalid_request`，不会进入 token。
- 新 token 使用 `v3.<keyId>.<payload>.<signature>`：payload 在原 7 个字段后追加第 8 个字段（逗号分隔的排序角色列表），签名覆盖整个 `v3.<keyId>.<payload>`。key ring 持钥、未知 key id 拒绝等规则与 [ADR 0016](0016-embed-token-signing-key-rotation.md) 相同。
- `v1` 和 `v2` token 仍按原规则验签并接受，但解析出的 `Principal.roles()` 为空集；不会让旧 token 自动获得 `approver`。旧 6 参数 `Principal` 构造器也保持，角色默认为空。
- `Principal` 增加不可变 `Set<String> roles`。角色是平台以后连接器级 RBAC 的通用声明，但本轮**只有 `approver` 一个角色有语义**，其他角色目前不授予任何权限。

### 2. 审批访问策略独立于 Controller

新增核心类 `ApprovalAccessPolicy`（`agentx-core`，不依赖 HTTP）：

- `isOwner(principal, run)`：tenant、workspace、externalUserId、agent 四个维度都相等；沿用现有资源归属定义。
- `isScopedApprover(principal, run)`：`principal.roles()` 含 `approver`，且 tenant、workspace、agent 三项相等（不要求 externalUserId 相同）。
- `mayView = isOwner || isScopedApprover`。
- `mayDecide`：
  - 默认 `requireIndependentApprover=false`：owner 可以决定；同作用域 approver 也可以决定。
  - `requireIndependentApprover=true`：owner **不能**决定（即使 owner 自己的 token 也带 `approver` 角色）；只有同作用域、externalUserId 不同的 approver 可以决定。

`ToolApprovalService` 新增带 `Principal` 的方法 `list(Principal, runId)` / `decide(Principal, runId, approvalId, approve)`，在业务入口调用 `ApprovalAccessPolicy`；原先不带 `Principal` 的 `list(runId)` / `decide(..., decidedBy)` 仍保留为平台内部/测试用入口，行为不变。`ApprovalController` 改为调用带 `Principal` 的方法，不再自行 `runs.requireOwned`。

错误语义：

- 不存在、跨作用域、或既不是 owner 也没有同作用域 `approver` 角色：`404 not_found`，不泄露 run 存在性。
- owner 在独立审批模式下尝试决定：`403 forbidden`（`An independent approver is required to decide this approval`）；owner 仍可 `GET` 查看审批参数。
- 已批准/已拒绝、run 已终结等既有冲突继续返回 `409`；审计行与事件字段不变。

### 3. 配置与使用

```yaml
agentx:
  approval:
    require-independent-approver: ${AGENTX_APPROVAL_REQUIRE_INDEPENDENT_APPROVER:false}
```

默认 `false` 保持旧行为和已有集成。宿主后端签发审批人 token 的请求示例：

```json
{
  "tenantId": "tenant-a",
  "workspaceId": "workspace-1",
  "externalUserId": "bob",
  "agentId": "agent-1",
  "ttlSeconds": 900,
  "roles": ["approver"]
}
```

`bob` 的 token 可以 `GET /v1/runs/{runId}/approvals` 和 `POST .../approve|reject`，但仅限 tenant-a / workspace-1 / agent-1 内的 run。run owner 可以 `GET` 自己 run 的审批（查看参数）；开关为 `true` 时批准/拒绝返回 `403`。

宿主需要把 runId 传给审批人（或自行投递待办）。当前没有跨 run 的待审批队列端点；审批人拿到 runId 后可以查看该 run 的所有审批。没有新增数据库表或列：`decidedBy` 从 v0.11 起已存在，角色在签名 token 中。

## 边界与非目标

- **不是多级/双人审批**：只要求“不是同一个用户”；不要求两名独立审批人，也没有顺序审批、条件批准、升级、撤回、批量批准或审批原因/评论。
- **没有跨 run 待办队列**：审批人需要 host 提供 runId；`GET /v1/runs/{runId}/approvals` 仍只列出该 run 的审批。事件 `approval.requested` 仍不会广播给审批人（只发在 owner 的 run SSE 流里）。
- **不是连接器级 RBAC**：`approver` 不能使用他人的会话、事件或运行 API，只能查看审批并决定；连接器工具仍然只能通过现有 `ReadOnlyToolProvider` / `WriteToolProvider` 的 tenant/workspace/agent/user 作用域提供，角色不改变工具可见性。
- **角色管理仍由宿主完成**：没有角色管理 API、OIDC/SSO、审批人目录或权限等级；管理员密钥签发带角色 token 仍是引导能力。旧 token 没有角色；角色不可由请求体或模型参数覆盖。
- **不是审批结果回滚**：批准写工具仍由 `ToolApprovalGate` 和 `agentx.approval.*` 的 TTL、取消、幂等与保留期规则控制；独立审批人决定后，写工具的前置条件不变。审批仍占 worker 并发槽位。
- 没有撤销列表；短时 token 的过期与签名密钥轮换仍是角色撤销的主要手段。

## 验证

- `EmbedTokenServiceTest`（13 个，新增 3 个）：带 roles 的 `v3` token 往返、排序/去重、无角色 token 空集合；非法角色名、超 16 个、null 角色拒绝；v1/v2 旧 token 仍验证且 roles 为空。
- `ApprovalAccessPolicyTest`（4 个）：默认模式 owner 自批；同作用域 approver 可查看/决定；无角色或跨 tenant/workspace/agent 拒绝；独立模式下 owner（包括带 approver 角色的 owner）可以查看但不能决定，另一个同作用域 approver 可以决定。
- `ApprovalFourEyesApiTest`（1 个）：真实 Spring HTTP 应用开启独立审批模式；owner 查看成功、自批 `403`、用管理员签发带 `approver` 角色的 bob token 查看并批准成功（`decidedBy=bob`）、owner 带角色仍 `403`、无角色/跨 agent/跨 tenant 审批人 `404`、重复批准幂等、相反决定 `409`。
- 既有 `ToolApprovalApiTest` 在默认模式下继续通过（owner 自批、另一个无角色用户 `404`、取消、事件、脱敏）。
