# 0299 · Agent 配置契约、发布版本与控制台（AX-005～015）

2026-12-28 · 状态：已实现并纳入统一验收 · 关联 [下一轮计划](../docs/NEXT_ITERATION.md)

## 背景与取舍

本轮交付两个可演示成果：一条命令完成可重复验收，以及在独立控制台创建、保存、发布、调试 Agent。设计上优先保证**作用域正确、发布不可变、旧运行不受新发布影响、浏览器不接触管理员密钥**，而不是先做完整 RBAC 或多模型管理。

首版有意限制：

- 只支持一个服务端预配置模型引用 `default`；模型端点、密钥由服务端启动配置提供，控制台不接收端点或凭据。
- 控制台认证是部署配置中的**试点管理员身份**，会话保存在单实例内存中；不是 OIDC/SSO，也不支持多实例会话共享。
- Agent 编辑器只允许绑定**只读工具名**。写工具仍走既有 `WriteToolProvider`、审批门禁和角色/作用域检查，不由 Agent 版本绑定。
- 没有删除 Agent 或版本、没有跨重启审批恢复、没有真实 ERP 写入。

## 数据与访问契约（AX-005）

### 作用域与标识

- 所有管理路由的作用域只来自服务端控制台会话：`tenantId + workspaceId`。
- Agent 主键为 `(tenant_id, workspace_id, agent_id)`；相同 `agentId` 可以在不同租户独立存在。
- 越界或未知 Agent 统一返回 404，不泄露存在性。

### 草稿

草稿字段：`name`（trim 后 1..200）、`description`（≤2000）、`systemPrompt`（非空且 ≤20000）、`modelRef`（当前只接受服务端提供的 `default`）、`tools`（最多 64 个唯一只读工具名，按字典序保存）、`revision`、`updatedAt`、`updatedBy`。

- 创建草稿以 `revision=1` 开始。
- 每次保存必须携带客户端最后读到的 `revision`；数据库条件 UPDATE 成功后 `revision+1`。
- 修订不匹配返回 `409 conflict`（`Agent draft has been modified; reload and retry`），不会覆盖新修订。
- 提示词正文不写日志、不进入事件或分析指标。

### 发布版本

- 发布请求必须携带草稿 `revision`。验证当前工具绑定的每个名称都在该作用域的已配置只读目录中存在；写工具或已移除工具使发布返回 `400`。
- 一个事务内以条件 UPDATE 校验 `revision`、且要求该修订尚未发布，同时递增 `latest_version`/`published_version`，再向 `agentx_agent_version` 追加不可变快照。相同修订的并发发布只会成功一次，其余返回 409。
- 版本内容只追加，不提供更新/删除。编辑草稿不会改变任何已发布版本。
- 回退流程：`POST /console/api/agents/{agentId}/versions/{version}/restore-draft` 将旧版本内容复制为**新的草稿修订**（需要当前草稿 revision），管理员随后重新发布，生成新的版本号；旧版本保留。

### 运行与版本引用

- `RunService.start` 在幂等重放判定之后、配额计数之前解析 Agent：
  - 没有托管定义 → 未托管 legacy 运行，`agentVersion=null`，运行时收到 `agentConfig=null`，沿用宿主全局提示词/行为。
  - 有托管定义但尚未发布 → 返回 409 `Agent is not published`，不创建 Run。
  - 有已发布版本 → 入队时固定 `agentVersion`，写入 `agentx_run.agent_version`。
- Worker 执行时按 `run.agentVersion` 重新读取不可变版本，不接受请求体、模型参数或会话上下文改变提示词/工具。版本缺失时该 Run 以固定错误 `Agent configuration is not available` 失败，绝不回退到全局配置。
- 幂等重放返回原 Run 及其原 `agentVersion`；排队期间发布新版本不会改变旧 Run。
- `RunView` 追加 `agentVersion`（旧运行/未托管为 null）；旧字段保持不变。
- `RuntimeRequest.agentConfig` 是服务端解析的内部字段，承载版本、提示词、模型引用和只读工具名集合，不进入公共响应。

### 工具绑定与当前授权的交集

`ManagedAgentReadOnlyTools` 在所有既有授权层（provider 作用域、连接器 allowlist、角色门、访问策略）之后，对托管运行再按已发布版本的只读工具名集合过滤。绑定为空时运行看不到只读工具；工具被移除、连接器禁用、作用域/角色收窄或访问策略拒绝时，实际可调用工具只会比绑定更少。旧版未托管运行保持原有行为。

## 接口示例（控制台受限路由）

所有 `/console/api/**` 路由要求同源 HttpOnly 会话 Cookie；写请求还必须携带与当前会话一致的 `X-AgentX-CSRF-Token`。它们不接受 `X-AgentX-Admin-Key`，也从不把管理员密钥下发到浏览器。默认 `agentx.console.enabled=false` 时全部返回 404。

```http
POST /console/api/auth/login
Content-Type: application/json

{"username":"pilot-admin","password":"<部署配置中的试点口令>"}
```

成功响应设置 `AGENTX_CONSOLE_SESSION`（HttpOnly、SameSite=Strict、Path=/console；HTTPS 或 `cookie-secure=true` 时 Secure），响应体返回会话作用域和 CSRF token。演示口令只来自部署配置/环境变量。

```http
GET  /console/api/agents?limit=50&cursor=...
POST /console/api/agents
GET  /console/api/agents/{agentId}
PUT  /console/api/agents/{agentId}/draft
POST /console/api/agents/{agentId}/publish
GET  /console/api/agents/{agentId}/versions
POST /console/api/agents/{agentId}/versions/{version}/restore-draft
GET  /console/api/agents/{agentId}/tools?query=...
GET  /console/api/workspace
GET  /console/api/connectors/catalog?query=...
POST /console/api/agents/{agentId}/debug-token
```

创建草稿示例：

```json
{
  "agentId": "support-assistant",
  "name": "客服助手",
  "description": "只读查询示例",
  "systemPrompt": "你是客服助手，只读取已授权数据。",
  "modelRef": "default",
  "tools": ["orders_read"]
}
```

保存草稿：

```json
PUT /console/api/agents/support-assistant/draft
X-AgentX-CSRF-Token: <session csrf>

{"revision":1,"name":"客服助手","description":"","systemPrompt":"新的提示词","modelRef":"default","tools":[]}
```

发布与版本响应示例：

```json
POST /console/api/agents/support-assistant/publish
{"revision":2}

{
  "version": 1,
  "sourceRevision": 2,
  "name": "客服助手",
  "systemPrompt": "新的提示词",
  "modelRef": "default",
  "tools": [],
  "publishedAt": "2026-12-28T09:00:00Z",
  "publishedBy": "pilot-admin"
}
```

状态与错误语义：

| 场景 | HTTP | 行为 |
| --- | --- | --- |
| 无/过期控制台会话、注销后重放旧 Cookie | 401 | 不返回任何资源；过期会话从内存移除 |
| 缺少/错误 CSRF、跨站 Origin | 403 | 不执行写入 |
| 未知或越界 Agent/版本 | 404 | 不泄露其他主体数据 |
| 保存/发布使用旧 revision、重复发布 | 409 | 返回固定冲突文案；旧修订不覆盖 |
| 绑定写工具或不可用工具 | 400 | 发布失败，不生成版本 |
| 控制台默认关闭 | 404 | 所有控制台路由不可用 |
| Agent 托管但未发布时启动 Run | 409 | `Agent is not published`，不创建 Run |

## JDBC 与迁移（AX-006）

V13 迁移只追加：

- `agentx_agent_definition`：复合主键 `(tenant_id, workspace_id, agent_id)`，保存草稿内容和 `revision/latest_version/published_version/published_revision` 计数。
- `agentx_agent_version`：复合主键 `(tenant_id, workspace_id, agent_id, version)`，保存不可变快照。
- `agentx_run.agent_version BIGINT NULL`：Run 的发布版本引用；旧行为 null。

并发控制使用跨 SQLite/PostgreSQL 的条件 UPDATE，不依赖 `SELECT ... FOR UPDATE`：

- 草稿保存：`WHERE ... AND revision=?`。
- 发布：在事务内 `WHERE ... AND revision=? AND published_revision<>revision`，成功后读取草稿并 INSERT 版本；唯一主键兜底。
- 列表按 `(updated_at DESC, agent_id DESC)` keyset 分页，`limit` 默认 50、范围 1..200，游标只是位置不是授权凭证。

迁移测试覆盖全新库、V12 → V13 升级、SQLite 重启后草稿/版本保留、H2 并发发布/残留修订冲突；PostgreSQL 实库测试追加并发发布只产生一个版本的用例。

## 控制台与调试（AX-007/008/012/013）

- `agentx-console/` 是 Vue 3 + TypeScript + Vite 前端，构建产物位于 `agentx-console/dist`，由服务端按 `agentx.console.static-dir` 提供；`base` 使用相对路径，无内联脚本，服务端为 HTML 设置同源 CSP。
- 会话 Cookie：`HttpOnly`、`SameSite=Strict`、`Path=/console`，生产启用 Secure；会话默认 30 分钟过期；注销后旧 Cookie 重放返回 401。内存会话适合单实例试点，多实例共享不是本轮范围。
- 前端不使用 localStorage/sessionStorage 保存身份、调试 token 或管理员密钥；调试 token 只存在组件内存；所有模型文本使用文本插值/DOM 文本，不渲染为 HTML。
- 调试身份是 `POST /console/api/agents/{agentId}/debug-token` 签发的短时 embed token，作用域固定为会话租户/工作区/该 Agent，`externalUserId=console-debug:<管理员>`，无角色；调试面板只用既有 SDK 发起会话、发送、取消、SSE 回放、运行列表和终态查询。列表只包含该调试主体有权查看的 Run。
- `agentx.runtime=contract` 是本地验收用确定性运行时（非语言模型）：回复只包含实际发布的版本号、实际收到的系统提示词 SHA-256 前缀、以及授权链实际暴露的只读工具名；用于验证提示词/工具集合确实进入运行链路。它不调用写工具，生产默认仍是 `echo`。
- 工作台与工具目录：`/console/api/workspace` 只返回当前会话作用域的数据库健康布尔值、HTTP/MCP 工具计数和模型引用选项；`/console/api/agents/{agentId}/tools` 读取与运行时相同的管理配置与 MCP 已发布快照，按租户/工作区/Agent 作用域过滤，标出 `source`、`readOnly`、`bindable`。浏览器不直连 admin-key 接口。

## 独立审批页面（AX-014）

- 审批人使用**独立 Cookie** `AGENTX_CONSOLE_APPROVER_SESSION` 和独立登录路由 `/console/api/auth/approver/login`，不存在“管理员自动是审批人”的路径；审批人会话也不能调用 Agent 管理路由。
- `POST /console/api/approvals/token` 仅在有效审批人会话语义下签发带 `approver` 角色的短时 embed token；前端只通过 SDK `listPendingApprovals/getApproval/approve/reject` 操作公开审批 API，展示批准票数、授权详情和可选理由。
- 拒绝不调用写工具、同一批准最多触发一次合成写入仍由既有后端审批门禁/幂等路径保证（见运行时写工具测试与 HTTP 写端到端测试）；控制台只复用这些 API。
- 未配置审批人身份时，工作台隐藏审批入口，审批路由没有审批人会话会被服务端拒绝。
- `agentx.console.acceptance.enabled` 默认 false；仅本地浏览器验收脚本启用一个只做“运行中 Run + PENDING 审批”种子的受限接口，用于验证页面流程，它不调用写工具，不属于生产接口。

## 兼容性检查清单

- [x] 旧 `POST /v1/sessions`、`/v1/runs`、events、SSE、审批 API 的路径/状态码/字段保持；`RunView` 只追加 `agentVersion`。
- [x] 旧 Run（`agent_version` 为 null）继续使用全局运行配置；迁移 V13 对既有 `agentx_run` 行不回填版本。
- [x] 运行时适配器保留旧的 `AgentRuntime`/`RuntimeRequest` 构造器重载，新增 `agentConfig` 只由核心运行链路填充。
- [x] 未托管 Agent 不变成“已托管未发布”，不会因定义表为空而失败。
- [x] 已托管未发布 Agent 在起始阶段拒绝，不消耗 run-start 配额，不生成 Run。
- [x] 幂等重放返回原 Run 与原固定版本。
- [x] 写工具审批、四眼、quorum、reason、审计和配额语义不变；只读绑定不能授予任何写权限。
- [x] 控制台默认关闭；原 admin-key 路由与 `/v1/**` CORS 白名单不变。

## 验收与复现

```powershell
# 本地统一验收（Maven 默认测试 + SDK/控制台单测/类型检查/构建 + Node 宿主）
./scripts/verify-all.ps1 -Profile Local -NodePath 'D:\project\nvm\v22.17.1\node.exe'

# 脚本自测：成功、子命令失败、缺依赖/缺 Docker 阻塞、Full 接线与旧 JAR 干扰
./scripts/verify-all.tests.ps1

# 真实浏览器控制台端到端（需要已构建的前端包和可用的 Edge/Chrome）
./scripts/verify-console-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.299.0-SNAPSHOT.jar -NodePath 'D:\project\nvm\v22.17.1\node.exe'

# Full（Docker PostgreSQL 16、官方 MCP SDK 本地对端、管理观测、Edge/Chrome、控制台端到端）
./scripts/verify-all.ps1 -Profile Full -NodePath 'D:\project\nvm\v22.17.1\node.exe'
```

每次构建报告在 `target/verification/<run>/report.json` 与 `summary.md`，只记录提交、工作区是否有变更、版本、环境布尔/版本信息、JAR 路径与 SHA-256、各步骤耗时/结果；不包含令牌、凭据、提示词正文或原始工具参数。真实外部 MCP/业务系统和在线模型验收仍按 [验收运行手册](0035-acceptance-runbook.md) 单列，不由 Full 或 contract 运行时推断。
