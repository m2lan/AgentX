# 下一轮开发任务清单｜写操作治理、多模型与企业权限（阶段四 + 阶段二试点）

2026-12-29 · 状态：**M1/M2 已实现并纳入统一验收；M3 条件触发（外部依赖待就绪）** · 基线：`v0.299 + M0 质量收口` → `v0.300` · [返回路线图](ROADMAP.md) · [上轮归档（v0.299）](iterations/v0.299-engineering-and-console.md)

> 本文档为正式可指派的下一轮任务清单，**不包含已实现代码**。执行人请按各任务的前置依赖、模块边界与验收标准逐项交付，每完成一项在对应卡片勾选并附测试/报告路径。

## 1. 目标与执行策略

在 v0.299（统一验收体系 + 托管 Agent 配置与试点控制台 MVP）与 M0 质量收口完成后，平台已具备可重复验收基线与完整本地闭环。本轮承接 [ROADMAP.md](ROADMAP.md)，重点解决生产落地前的两个 P0 缺口：

1. **写操作治理（阶段四核心，M1）**：将审批决定与写工具执行状态解耦，建立持久化执行台账与对账能力，打通跨重启审批挂起/恢复原型，彻底杜绝“上游结果未知时盲重试”。
2. **多模型与企业级权限（阶段四后半，M2）**：让 Agent 版本中的 `modelRef` 真正驱动服务端多模型路由，升级控制台为多账号/多角色/持久化会话与变更审计，补齐策略版本化与 Agent 生命周期管理。
3. **真实业务试点（阶段二，M3，条件触发）**：在 `wl95` 测试接口、最小权限测试账号与真实模型 Key 就绪后，按“只读先行、写工具受 M1 门禁保护”的原则推进接入。

**执行原则**：

- M1 与 M2 均可在本地（SQLite + H2 + Docker PostgreSQL 16 + 本地合成写工具）独立完成，不等待外部系统。
- 正式开放任何真实业务写入前，**必须完成 M1 的 `AX-010A` 与 `AX-010B`**（确保可追踪、可核销、结果未知禁止盲重试）。
- 严格遵守 [AGENTS.md](../AGENTS.md) 中的模块依赖方向与核心安全不变量；新增数据库变更只追加迁移脚本（从 **V14** 起顺序编号），绝不修改已发布迁移。

## 2. 里程碑与工期总表

| 里程碑 | 任务编号 | 优先级 | 预计人日 | 演示与交付结果 |
| --- | --- | --- | ---: | --- |
| **M1 · 写操作执行台账与跨重启审批恢复** | AX-010A、AX-010B、AX-010C | P0 | 7～9 | 审批与执行解耦；结果未知可查可核销且零盲重试；通过服务重启、并发领取、超时丢回执三类演练 |
| **M2 · 多模型路由、企业权限与策略生命周期** | AX-017、AX-018、AX-019 | P0 | 6～8 | 多 `modelRef` 真实路由；多角色/持久化会话/管理操作审计；策略版本回滚与 Agent 归档 |
| **M3 · 真实业务试点（`wl95`）** | AX-004、AX-009 | P0（条件触发） | 5～8 | 宿主接入嵌入组件与用户委派；2 个真实只读接口 + 1 个测试环境审批写接口通过端到端核对 |

总计 **18～25 人日**（不含外部接口协调与账号等待时间）。

---

## 3. M1 · 写操作执行台账与跨重启审批恢复（阶段四前半，P0）

### AX-010A · 写调用执行台账与状态机（3 人日）

- **前置依赖**：无（基于 v0.299 + M0 基线）。
- **涉及模块与迁移**：
  - `agentx-protocol`：新增只读视图 DTO（如 `WriteExecutionView`），不包含写工具原始参数与上游响应正文。
  - `agentx-core`：在 `core/approval/` 或新包 `core/execution/` 定义 `WriteExecutionStatus`、`WriteExecutionRecord`、`WriteExecutionStore` 与状态机规则。
  - `agentx-persistence-jdbc`：新增迁移 **`V14__write_execution_ledger.sql`**，并在 `JdbcSchemaMigrator` 登记。
  - `agentx-runtime-agentscope`：在审批通过准备调用 `WriteTool` 前登记台账并按结果更新终态。
- **数据与状态契约**：
  - 状态枚举：`PENDING_EXECUTION` → `EXECUTING` → `SUCCEEDED` / `FAILED` / `UNKNOWN_OUTCOME`（支持人工核销 `UNKNOWN_OUTCOME` → `RESOLVED_SUCCEEDED` / `RESOLVED_FAILED`）。
  - 台账关键字段：`execution_id`（主键）、`approval_id`（唯一约束，直接复用为上游幂等键）、`run_id`、`tool_call_id`、`tool_name`、`tenant_id`/`workspace_id`/`agent_id`/`external_user_id`、`status`、`idempotency_key`、`receipt_digest`（脱敏摘要或上游业务单号，不含敏感正文）、`failure_class`（固定安全分类码）、`attempt_count`、`created_at`/`updated_at`/`finished_at`、`resolved_by`/`resolution_note`。
  - 并发更新采用跨 SQLite/H2/PostgreSQL 的条件 `UPDATE`，禁止 `SELECT ... FOR UPDATE`。
  - **关键语义**：审批进入 `APPROVED` 后，必须先条件写入 `EXECUTING`（唯一占用）才允许调用底层 `WriteTool`；网络超时、连接断开、进程崩溃或回执不可解析一律落为 `UNKNOWN_OUTCOME`，**严禁自动重试或将 `FAILED` 与 `UNKNOWN_OUTCOME` 混淆**。
- **不可违背边界**：
  - 不得把写工具参数、上游错误正文、请求 header 或用户凭据写入台账。
  - 不得在未取得 `APPROVED` 状态前创建或推进 `EXECUTING`。
- **必补测试与退出证据**：
  - [x] 状态机单测：合法/非法迁移、重复领取拦截、`UNKNOWN_OUTCOME` 禁止重新进入 `EXECUTING`。（`WriteExecutionStatusTest`、`WriteExecutionLedgerTest`）
  - [x] `JdbcWriteExecutionStoreTest`（SQLite 重启 + H2 并发抢占）与 `SchemaMigrationTest`（全新库 + V13→V14 升级）。
  - [x] `PostgresJdbcAcceptanceTest`：PostgreSQL 并发领取同一 `approval_id` 仅允许一次执行。
  - [x] 运行时测试：合成写工具抛超时/IO 异常时台账落为 `UNKNOWN_OUTCOME`，且调用次数严格为 1。（`AgentScopeRuntimeWriteToolTest`）

### AX-010B · 对账查询、人工核销 API 与控制台核对视图（2～2.5 人日）

- **前置依赖**：AX-010A。
- **涉及模块**：
  - `agentx-core`：`WriteExecutionService`（按主体/作用域过滤查询、keyset 分页、人工核销状态迁移与审计记录）。
  - `agentx-server`：公开/受限查询与核销路由（如 `GET /v1/approvals/executions`、`POST /v1/approvals/executions/{executionId}/resolve`）及控制台同源代理/接口封装（保持 `/console/api/**` 不接触 Admin Key）。
  - `agentx-console`：在 `ApprovalsView.vue` 新增“待审批 / 执行台账与异常核对”切换视图，展示状态、幂等键、时间、脱敏回执摘要与核销操作弹窗（仅对 `UNKNOWN_OUTCOME` 开放核销）。
- **接口与权限契约**：
  - 列表查询沿用 keyset 游标（禁止 offset），只对同 tenant/workspace/agent 且带 `approver` 或 `auditor` 角色的主体开放；`auditor` 仅只读，不可核销。
  - 人工核销仅限 `approver` 角色，必填核销结论（`succeeded`/`failed`）与非空核销说明（最多 500 字符），记录 `resolvedBy` 与 `resolvedAt`；幂等重复同结论返回 200，相反结论返回 409。
  - 可选开启独立审批时（`require-independent-approver=true`），发起人不可自行核销（403）；越界或未知资源统一返回 404。
- **不可违背边界**：
  - 人工核销只更新台账结论与核对记录，**绝不再次调用写工具**。
  - 控制台管理员会话仍不自动获得核销权限，必须通过独立审批人身份操作。
- **必补测试与退出证据**：
  - [x] API 集成测试：401/403/404/409、越权隔离、auditor 只读不可核销、四眼限制。（`ApprovalExecutionApiTest`、`ConsoleApiTest`）
  - [x] `ApprovalsView.test.ts`：覆盖执行列表筛选、`UNKNOWN_OUTCOME` 核销提交与冲突刷新。
  - [x] 端到端截图或脚本断言：合成 `UNKNOWN_OUTCOME` 记录在审批页可见并可完成核销留痕。（`ApprovalExecutionApiTest`、`ApprovalsView.test.ts`、真实浏览器 E2E `execution-ledger-resolve`）

### AX-010C · 跨重启审批挂起与最小上下文恢复原型（2～3.5 人日）

- **前置依赖**：AX-010A。
- **涉及模块与迁移**：
  - `agentx-core` / `agentx-persistence-jdbc`：设计并实现最小挂起上下文存储（如 **`V15__approval_resume_checkpoint.sql`**，先输出简短 ADR 明确设计取舍）。
  - `agentx-server` / `agentx-runtime-agentscope`：将原本进程内阻塞等待审批的线程模型改为可选的“持久化挂起 → 审批完成后由 worker 领取续执行”路径，保留旧轮询开关以便灰度对比。
- **设计与安全契约**：
  - 最小恢复上下文只保存继续执行所需的结构化元数据（`run_id`、`approval_id`、`agent_version`、`tool_call_id`、`tool_name`、已确认结果摘要/校验和）；**严禁持久化模型思考链（ThinkingBlock）、原始凭据、长期 token 或完整框架内存对象**。
  - 审批通过后由 worker 带租约条件领取续执行任务，先检查 `AX-010A` 执行台账状态：若为 `SUCCEEDED`/`UNKNOWN_OUTCOME`，直接汇总结果或转人工核对，绝不二次发起写入。
  - 明确区分 `WAITING_APPROVAL`（或现有 `RUNNING` + checkpoint 标记——需在 ADR 中拍板并保持 `/v1` 客户端兼容，避免破坏旧 SDK 终态判定）。
- **必补测试与退出证据**：
  - [x] ADR 文档：`architecture/0300-durable-approval-resume.md`（说明状态兼容性、为何不重放整轮 ReAct、崩溃窗口处理）。
  - [x] **重启演练**：提交写操作触发审批 → 强制停止服务 → 重启服务 → 审批批准 → Run 正常完成且合成写工具精确调用 1 次。（`DurableApprovalRestartTest`）
  - [x] **并发领取演练**：两个 worker 同时抢占同一恢复任务，仅一个成功推进，写入次数为 1。（`JdbcApprovalCheckpointStoreTest`、`DurableApprovalRestartTest` 双 worker 场景）
  - [x] **超时丢回执演练**：模拟写工具上游已成功但响应超时断开，重启恢复后落为 `UNKNOWN_OUTCOME`，零盲重试。（`DurableApprovalRestartTest`）

---

## 4. M2 · 多模型路由、企业权限与策略生命周期（阶段四后半，P0）

### AX-017 · 服务端多模型配置与 `modelRef` 真实路由（2 人日）

- **前置依赖**：无（基于 M0 已加入的单模型 fail-fast 保护）。
- **涉及模块**：
  - `agentx-server`：扩展配置（如 `agentx.agents.models.<ref>.*`：provider/model/base-url/api-key-env/max-iters/max-retries），保持向后兼容默认 `default` 配置；移除 M0 在 `AgentScopeRuntimeConfiguration` 中加入的“超过 1 个 modelRef 启动拒绝”限制，改为按注册表校验每个 `modelRef` 完整可用。
  - `agentx-runtime-agentscope`：将单一 `Model` 改为 `ModelRegistry`（按 `request.agentConfig().modelRef()` 解析）；未托管/旧 Run 使用 `default`；找不到对应模型时 Run 固定失败，严禁静默回退。
  - `agentx-console`：在 `AgentDetailView.vue` / `AgentsView.vue` 展示各 `modelRef` 的非敏感元数据（显示名、说明，不含端点/Key）。
- **不可违背边界**：
  - 模型端点、API Key、敏感 header 只能由服务端配置提供，绝不下发到浏览器或进入 Agent 版本表。
  - `model.usage` 与 `model.cost` 必须记录实际命中的模型名，以便成本对账准确。
- **必补测试与退出证据**：
  - [x] 运行时测试：发布 Agent A（`default`）与 Agent B（`fast`）并发运行，各自命中正确模型且互不串用；版本引用已移除的 `modelRef` 时固定失败不回退。（`AgentScopeRuntimeTest`）
  - [x] 控制台测试：两个 `modelRef` 可选择、保存、发布并体现在版本历史中。（`AgentDetailView.test.ts`、`AgentsView.test.ts`、`ConsoleApiTest`）
  - [x] 配置校验测试：缺少 API Key 或 `agentx.agents.model-refs` 与模型注册表不一致时启动 fail-fast。（`AgentScopeRuntimeConfigurationTest`）

### AX-018 · 控制台多账号、多角色、持久化会话与管理操作审计（2.5～3.5 人日）

- **前置依赖**：无（可与 AX-010A 并行；若涉及新表须与 AX-010A/010C 协调迁移编号，如 **`V16__console_rbac_and_audit.sql`**）。
- **涉及模块与迁移**：
  - `agentx-server`：
    - 将 `ConsoleSessionService` 的单实例内存会话抽象为 `ConsoleSessionStore` 端口，提供 JDBC 持久化实现（支撑多实例共享与服务重启不掉线）。
    - 支持配置多管理员/工作区角色（如 `platform_admin`、`workspace_admin`、`approver`、`auditor`），保留现有单管理员环境变量配置作为平滑迁移兼容路径。
    - 预留 `ConsoleAuthProvider` 扩展点（本轮完成本地凭据适配器，接口设计兼容后续 OIDC/SSO 接入）。
    - 新增控制台管理操作审计表，记录“谁、何时、在哪个租户/工作区、做了什么动作（创建/更新草稿/发布/恢复版本/策略变更/登录/登出/核销）、目标 ID 与结果”，**不记录密码、token 或提示词正文**。
  - `agentx-console`：按当前登录角色动态控制侧边栏与按钮可见性（前端隐藏仅为 UX，服务端强校验），新增“操作日志”只读页面。
- **不可违背边界**：
  - 管理员身份仍不自动获得审批或核销权限；密码仅存哈希或来自部署注入，绝不落库明文。
  - 保留 HttpOnly、SameSite=Strict、Secure（HTTPS/强制）、CSRF、同源 Origin 与登录限流。
- **必补测试与退出证据**：
  - [x] 多实例会话测试：两个服务实例共用同一数据库，A 实例登录 Cookie 可在 B 实例验证并注销后全局失效。（`ConsoleMultiInstanceSessionTest`）
  - [x] RBAC 矩阵测试：`workspace_admin` 不可越租户/越权操作，`auditor` 只读不可写，管理操作审计完整且无敏感文本。（`ConsoleRbacAuditTest`）
  - [x] `verify-console-acceptance.ps1` 保持全绿并覆盖审计记录断言。（E2E 已追加并通过 `admin-audit-log` 步骤）

### AX-019 · 连接器访问策略版本化与 Agent 生命周期（1.5～2.5 人日）

- **前置依赖**：AX-018（共用管理审计写入能力；若先于 AX-018 开发可先定义 `AdminAuditRecorder` 接口占位）。
- **涉及模块与迁移**：
  - `agentx-core` / `agentx-persistence-jdbc`：
    - 访问策略支持不可变版本快照（草稿 → 校验 → 发布 → 回滚），与静态 `application.yml` 基线规则叠加时**只能收窄、不得放宽**（`deny` 优先）。
    - Agent 新增生命周期状态（`ACTIVE` / `ARCHIVED`），支持归档与恢复；已归档 Agent 禁止新建 Run（返回 `409 Agent is archived`），历史 Run、版本与审计仍可只读查询。
  - `agentx-server` / `agentx-console`：策略版本列表/模拟/发布/回滚 UI 与 Agent 归档/恢复按钮（带二次确认）。
- **不可违背边界**：
  - 策略模拟仍为纯只读评估，不执行工具，也不替代连接器 allowlist、角色门、审批或上游资源权限。
  - 不提供物理删除 Agent 或历史发布版本的接口。
- **必补测试与退出证据**：
  - [x] 单测/集成测试：策略发布回滚即时生效且不能突破静态配置 `deny`；已归档 Agent 拒绝启动新 Run 但历史 Run 查询返回 200。（`LayeredConnectorAccessPolicyTest`、`JdbcConnectorAccessPolicyStoreTest`、`ConsoleRbacAuditTest`）
  - [x] 并发发布冲突测试（SQLite + H2 + PostgreSQL）：返回 409 不覆盖。（`JdbcConnectorAccessPolicyStoreTest`、`PostgresJdbcAcceptanceTest`）

---

## 5. M3 · 真实业务试点 `wl95`（阶段二，条件触发，5～8 人日）

> **启动前提（外部依赖）**：① `wl95` 测试环境地址与只读/测试写接口 OpenAPI 文档已确认；② 最小权限测试账号与用户委派凭据方案已确认；③ 真实模型 API Key（如 `DASHSCOPE_API_KEY`）已提供。**未满足前本里程碑保持挂起，不阻塞 M1/M2。**

### AX-004 · 宿主后端嵌入与用户身份委派联调（2～3 人日）

- **前置依赖**：外部 `wl95` 测试环境就绪。
- **核心任务**：
  - 在 `wl95` 后端实现短时 embed token 签发对接（含 tenant/workspace/externalUserId/agentId 与角色裁剪），确保浏览器端不出现长期 Admin Key。
  - 在 `wl95` 前端通过 `<agentx-chat>` 或 `attachAgentXFrame` 嵌入聊天入口，验证精确 CORS 白名单、`frameOrigin`、严格 CSP 与主题适配。
  - 打通按用户委派凭据（`DelegatedCredentialProvider` 或按用户 OAuth 授权码 + PKCE），实测跨租户、跨用户与资源越权访问均被上游和平台双重拒绝。
- **退出证据**：
  - [ ] 脱敏联调报告：记录两个不同测试用户的会话隔离、越权 404/403 与凭据缺失安全失败结果。

### AX-009 · 两个真实只读工具与一个测试环境审批写工具试点（3～5 人日）

- **前置依赖**：AX-004，以及 **M1 的 AX-010A + AX-010B**（写工具上线前提）。
- **核心任务**：
  - 通过受控 OpenAPI 导入或 HTTP 连接器配置 2 个真实只读业务接口（如订单查询、库存查询），绑定到试点 Agent 发布版本。
  - 配置 1 个测试环境审批写接口（如创建草稿单），显式声明 `body` 字段映射、幂等 header（透传 `approvalId`）与独立审批策略。
  - 使用真实模型完成端到端对话调用与审批验收。
- **退出证据**：
  - [ ] 未批准、拒绝、过期时上游真实写入记录数为 **0**。
  - [ ] 同一批准重复提交时上游真实记录数严格为 **1**。
  - [ ] 人为制造超时丢回执时，台账准确落为 `UNKNOWN_OUTCOME` 并可在控制台完成人工核对与核销。
  - [ ] 全过程日志、公共事件与验收报告脱敏检查通过（无真实密钥、用户凭据、业务敏感正文）。

---

## 6. 多人并行指派建议

若由多名工程师并行推进，建议按以下模块边界切分，避免共享文件与迁移号冲突：

| 指派包 | 包含任务 | 主要独占目录 | 迁移号预留 | 协同约定 |
| --- | --- | --- | --- | --- |
| **包 A · 写治理内核** | AX-010A、AX-010C | `agentx-core/approval|execution`、`agentx-runtime-agentscope`、`agentx-persistence-jdbc` | `V14`、`V15` | 先冻结 `WriteExecutionView` 与状态枚举契约，再交包 C 做 UI |
| **包 B · 多模型路由** | AX-017 | `agentx-server/config/AgentScopeRuntimeConfiguration`、`agentx-runtime-agentscope`（ModelRegistry） | 无 | 与包 A 在 `AgentScopeRuntime` 仅各自改动模型选择与写工具分支，先定 PR 合入顺序 |
| **包 C · 控制台治理与权限** | AX-010B（前端+API）、AX-018、AX-019 | `agentx-console`、`agentx-server/console`、`agentx-server/web/Console*` | `V16`、`V17` | 迁移号严格顺延，合并主干前跑一次 `SchemaMigrationTest` 与 `verify-all.ps1 -Profile Full` |
| **包 D · 业务试点联调** | AX-004、AX-009 | 宿主 `wl95` 侧与试点配置文档/脱敏报告 | 无 | 不复制任何 `wl95` 代码进 `agentx-platform`；写工具联调等包 A/C 合入后启动 |

## 7. 本轮验收清单

| 验收项 | 预期结果 | 证据形式 |
| --- | --- | --- |
| 写执行台账与并发抢占 | 同一 `approval_id` 并发仅执行一次；超时/断开落 `UNKNOWN_OUTCOME` 且零自动重试 | SQLite + H2 + PostgreSQL 测试 |
| 对账查询与人工核销 | 越权 404/403，`auditor` 只读，核销不触发二次写入，冲突 409 | API 测试 + Vitest + 控制台 E2E |
| 跨重启审批恢复原型 | 重启/并发/丢回执三类演练全部符合预期，无思考链或凭据落库 | ADR + 演练日志 + 测试 |
| 多模型真实路由 | 两 Agent 并发命中各自 `modelRef`，成本与用量记入实际模型名 | 运行时集成测试 + 控制台测试 |
| 多角色、持久化会话与操作审计 | 多实例共享会话、注销全局失效、操作审计完整且脱敏 | API/JDBC 测试 + E2E |
| 策略版本与 Agent 归档 | 策略只收窄不突破静态 `deny`；归档 Agent 禁新 Run 保历史 | 核心/JDBC/API 测试 |
| `verify-all.ps1 -Profile Full` | 全部必跑步骤通过、exit 0、`workspaceDirty=false` | `target/verification/<run>/summary.md` |

## 8. 本轮范围之外

- 多 Agent 协作编排、可视化工作流编排器、代码执行沙箱、语音能力。
- 知识库 / RAG 与长期记忆（路线图阶段五）。
- 完整计费/账单结算系统与连接器市场。
- 大规模压测、跨引擎浏览器矩阵（Firefox/Safari）、生产 Kubernetes 高可用部署（路线图阶段六）。
- 正式开放面向真实生产数据的无人值守业务写入。

## 9. 变更与汇报规范

- 每次合入涉及代码或迁移的发布，同步更新 `CHANGELOG.md`、必要 ADR 与相关测试；纯复验不改 POM 版本。
- 统一验收脚本：`./scripts/verify-all.ps1 -Profile Local`（开发阶段）和 `./scripts/verify-all.ps1 -Profile Full`（里程碑合并前必跑）。
- 如需查阅 v0.299 完整实施与 M0 收口记录，请见 [docs/iterations/v0.299-engineering-and-console.md](iterations/v0.299-engineering-and-console.md)。
