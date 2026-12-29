# AgentX Platform 开发约束

本目录是从零构建的独立平台，不属于根目录的 ERP + Spring AI 项目。不要将 `wl95/`、`agent-standalone/` 的类、模型、装配或数据库表复制进来。

> 历史逐版本约束细则（v0.12–v0.298）已完整归档至 [architecture/CONSTRAINTS_ARCHIVE.md](architecture/CONSTRAINTS_ARCHIVE.md)。本文件保留模块边界、不可违背的核心不变量与当前版本约束，体积保持在规则上下文上限以内。

## 模块规则

- `agentx-protocol`：公共 wire contract，无 Spring、模型 SDK 或运行时依赖。
- `agentx-core`：领域、应用服务、端口。不得依赖 HTTP、Spring、AgentScope 或模型客户端。
- `agentx-knowledge`：纯 Java 知识库文档解析、父子分块、混合检索与 `knowledge_search` 工具；只依赖协议/核心、Jackson、PDFBox 与 POI，严禁依赖 Spring 或 AgentScope。
- `agentx-server`：HTTP 适配器、认证/会话与装配；业务规则不要写进 Controller。
- `agentx-persistence-jdbc`：数据库适配器；状态迁移与事件的原子性在此模块内完成，不要拆回服务层各自写库。
- `agentx-runtime-agentscope`：只把 AgentScope 事件适配成 `AgentRuntime`/`RuntimeOutput`。AgentScope、Spring 类型不得进入核心或协议；每轮运行创建新 `ReActAgent`，不要跨租户或跨 run 共享携带会话状态的 Agent 实例。
- `agentx-connector-http`：配置驱动的 HTTP 连接器（只读 `HttpReadOnlyTool` 仅 GET；写工具 `HttpWriteTool` 实现 `WriteTool`，支持显式 POST/PUT/PATCH/DELETE），不依赖 Spring/AgentScope。禁止模型控制 host、method、任意 header、重定向或响应正文上限；只读配置禁止加 `method` 开关。
- `agentx-connector-mcp`：配置驱动的受控 Streamable HTTP MCP 客户端，只依赖协议/核心、JDK HttpClient 和 Jackson，不依赖 Spring/AgentScope。只做显式白名单工具到 `ReadOnlyTool`/`WriteTool` 的映射；只读分类只来自管理员 `read-only-tools`，忽略服务器 `annotations.readOnlyHint`。
- `agentx-console`：独立试点管理控制台（Vue 3 + TypeScript + Vite，自写组件），产物由服务端从 `agentx.console.static-dir` 同源提供；默认关闭。
- `embed-sdk`：零运行时依赖的浏览器 ES module SDK、`<agentx-chat>` Web Component 与 iframe 嵌入页/host helper；只依赖公开 `/v1` 接口与短时 embed token。
- 后续扩展模块（如 `agentx-connector-sdk`、运行时适配器）只能依赖协议/核心，反向依赖禁止。

## 不可违背的核心边界

### 1. 身份、作用域与角色
- 租户、工作区、用户、Agent 的归属以服务端解析出的主体为准，不信任请求体、查询参数或模型参数；未知或越界资源统一返回 `404`。
- 公共响应只使用平台自己的类型；不暴露框架内部事件、异常栈或模型原始对象。
- 不在源码、测试、日志、前端产物或默认配置中写入真实密钥。测试使用合成的非生产密钥。
- embed token 支持签名 key id 轮换（`signing-secret` 唯一签发，`verification-keys` 仅验证旧 token）；admin key 亦支持 `admin-verification-keys` 仅验证。
- 角色声明（`approver`、`auditor` 及连接器 `allowed-roles`）只能由宿主后端签发 embed token 时写入（最多 16 个，去重排序）；非空角色目录 `agentx.security.allowed-roles` 同时在启动时校验连接器与访问策略的静态 `allowed-roles` 及控制台审批人配置。
- CORS 仅允许显式配置的精确 origin 白名单（默认关闭、禁止通配符），不允许 `X-AgentX-Admin-Key`，仅额外暴露分页游标响应头（`X-AgentX-Audit-Next-Cursor`、`X-AgentX-Approval-Next-Cursor`、`X-AgentX-Session-Next-Cursor`、`X-AgentX-Run-Next-Cursor`）。

### 2. Run、租约、事件与 SSE
- 运行前授权；启动 Run 只入队（同会话支持 `Idempotency-Key`），后台 worker 通过 `claimForExecution`/`executeClaimed` 执行，禁止在 Controller 或 SSE 线程直接调用 runtime。
- 状态迁移必须经过 `RunStore` 并在同一事务内写对应事件；不要新增“先保存状态、稍后补事件”的路径。
- 所有 worker 的 delta/终态写入必须带 worker ID 和生效租约条件；不要绕过 lease fencing 或自动重跑过期 run。
- 不要假装流式；没有真实增量事件时，不把最终文本切片推送。SSE 只消费公共 `RunEvent` 与持久化事件，发送顺序是先读状态、再读事件。
- 会话历史只取同一 session、当前 run 创建前已成功的 run 的用户输入和最终回复，经过 `ConversationHistoryPolicy` 预算裁剪；不得混入失败/取消/并发后续 run 或工具原始结果。
- AgentScope 适配只把文本增量、工具生命周期（仅 `toolCallId`/`toolName` 和稳定状态）和 provider 报告的 `ModelUsage` 映射为平台事件；不得把 ThinkingBlock、原始 ToolUseBlock/参数、工具结果或异常对象发到公共 API。

### 3. 连接器、OpenAPI、MCP、OAuth 与访问策略
- 工具只能经 `ReadOnlyToolProvider` / `WriteToolProvider` 在认证后的 run 范围内授权；`ReadOnlyTool` 不得修改业务状态；工具参数、原始结果和异常不得写入公共事件、日志或错误文案。
- HTTP/OpenAPI/MCP 工具均须显式声明 `allowed-tenants`，禁止全局可见性、跟随重定向、向模型回传上游错误正文。
- OpenAPI 只读（`agentx.connectors.http.openapi`）仅导入显式 `allowed-operation-ids` 的 `GET` 标量参数；OpenAPI 写（`openapi-write`）独立导入 `POST`/`PUT`/`PATCH`/`DELETE` 与顶层标量 JSON 对象体；均只读本地 `classpath:`/`file:` JSON，忽略 spec security schemes，不接受外部/循环 `$ref`。
- MCP 仅支持配置驱动的 Streamable HTTP 与显式白名单；刷新失败保留旧快照；按用户委派凭据（`credential-header` + `DelegatedCredentialProvider`）缺失/空/异常时返回固定 `No delegated credential available`，不回退静态 header。
- OAuth client-credentials 为连接器共享身份（token 响应 64 KiB 有界流式读取），按用户授权码 + PKCE(S256) 为用户独立加密连接（schema V8）；两者 `allowed-tools` 互斥。共享 token 不是用户授权。
- 连接器访问策略（`agentx.connectors.access-policy`）只在 allowlist/scope/role 之后收窄工具，`deny` 优先；在 `toolsFor` 与每次 `invoke` 前都检查（使用带 run 角色快照的 `ToolInvocationContext`），拒绝返回固定 `Tool access denied by policy`。策略不能替代审批。
- V17 连接器策略按 tenant/workspace 版本化：草稿 revision 条件保存，发布/回滚只追加不可变版本；运行时为静态基线 + 当前发布版的分层门禁，两层都允许才允许，静态 DENY 永不突破，动态查询异常 fail-closed。策略模拟纯只读、不执行工具；策略变更仅 `platform_admin` 并写审计。

### 4. 写操作审批与等待槽位
- 写工具只能经 `WriteToolProvider` 进入 run，执行前必须通过 `ToolApprovalGate` 返回 `APPROVED`；拒绝、过期、取消或不可用均不得调用写工具。
- 审批查询/决定只对 run owner 或同 tenant/workspace/agent 且带 `approver` 角色的主体开放；`require-independent-approver=true` 时 owner 即使带 `approver` 也禁止自批（403）；支持多人投票门槛（V10）与可选决定理由（V12）。
- 批量审批 `POST /v1/approvals/batch-decide`（1–50 项）逐项复用单条审批权限与条件状态迁移，非原子且不得放宽四眼/quorum。
- 写执行台账（V14）必须先以唯一 `approval_id` 条件占据 `EXECUTING` 才能调用写工具；`UNKNOWN_OUTCOME` 只能人工核销，永远不得自动重试或回到 `EXECUTING`。台账不存参数、header、凭据、上游错误或回执正文。
- 审批决定与写执行状态解耦；`SUCCEEDED`/`FAILED`/`UNKNOWN_OUTCOME` 由台账记录，核销只改结论与留痕，绝不再次调用写工具；查询/核销只限同作用域的 `approver`/`auditor`，`auditor` 只读，四眼模式下发起人不可核销。
- 默认审批等待仍是阻塞轮询，只通过 `ToolApprovalWaitListener` 释放/重获 `WorkerSlots` permit，保持 `RUNNING` 并续租；`agentx.approval.durable-resume=true` 启用 V15 最小 checkpoint 原型与 `ApprovalExpiryWorker`（TTL 过期与孤立 checkpoint 清理），Run 保持 `RUNNING` + checkpoint，审批后由带 lease 条件的 worker 只续执行已批准写步骤，不重放整轮 ReAct。持久化上下文只允许结构化定位元数据与安全摘要，禁止 ThinkingBlock、参数、凭据、长 token 或框架对象。

### 5. 配额、成本、审计、SIEM 与告警
- 运行限流、token 配额（V6）与成本配额（V7）只按服务端解析主体和 epoch 对齐固定窗口在数据库跨实例原子累计；支持按主体 `overrides[]`；`model.usage`/`model.cost` 仅记录数值与模型标识，不存 prompt/参数/结果。
- 审计接口（`/v1/audit/tool-calls`、`/summary`、`/export`、`/deliver`）仅对带 `auditor` 角色的主体在 token 作用域内开放，只返回 7 个生命周期元数据字段；CSV 导出须中和公式注入。
- SIEM 自动调度使用 V9 `agentx_audit_siem_cursor` 租约，至少一次投递；管理指标/Prometheus/告警均为即时快照，无历史时间序列存储。
- 所有分页查询（会话、运行、审批待办、审计、Agent 列表）必须使用稳定全序与 keyset 游标，禁止 offset。

### 6. 数据库与迁移
- 本地默认 SQLite，H2 仅用于内存测试，生产目标 PostgreSQL；禁止恢复对 `SELECT ... FOR UPDATE` 的无条件依赖。
- 数据库结构变更只能追加 `db/migration/V<n>__*.sql` 并在 `JdbcSchemaMigrator` 登记，绝不修改/重排已发布迁移；V11 校验脚本 SHA-256，不匹配拒绝启动。新迁移须同时验证全新库与最近旧 schema 升级。
- V14 `agentx_write_execution` 与 V15 `agentx_approval_checkpoint` 是写治理的持久状态；迁移/领取/核销必须保持条件 UPDATE 与唯一审批围栏，新增测试需覆盖全新库与 V13→V14、V14→V15 升级。

### 7. 托管 Agent 配置、发布版本与控制台（v0.299 + M0）
- 托管 Agent 归属为 `(tenant_id, workspace_id, agent_id)`；作用域只来自服务端控制台会话。草稿更新必须按 `revision` 条件 UPDATE（冲突 409）；发布在单事务内校验修订与只读工具绑定并原子分配版本（并发发布最多成功一次）。已发布版本不可变，回退只通过“复制旧版本到新草稿后再发布”完成。
- `agentx_run.agent_version` 在 Run 入队时固定；Worker 按该版本读取不可变配置。已托管但未发布的 Agent 起始必须 409 失败关闭，禁止回退全局配置；旧 Run（null）与未托管 Agent 保持全局配置兼容。版本缺失时 Run 固定失败。
- Agent 编辑器与发布只允许绑定只读目录中的工具；`ManagedAgentReadOnlyTools` 在 provider/allowlist/角色门/访问策略之后取交集。写工具仍走独立 `WriteToolProvider` 与审批门禁。
- V17 Agent `status` 为 `ACTIVE`/`ARCHIVED`；归档仅阻止新建 Run（固定 `409 Agent is archived`），不得物理删除 Agent/版本，历史 Run/版本/审计保持只读；归档/恢复需要 Agent 写权限、二次确认和审计，旧已固定版本 Run 仍按原版本执行。
- 控制台默认 `agentx.console.enabled=false`。`/console/api/**` 与 admin-key `/v1/admin/**` 完全隔离，不接受也不下发 `X-AgentX-Admin-Key`。会话 Cookie 为 HttpOnly、SameSite=Strict、Path=/console（HTTPS 或强制时 Secure）；写请求校验 CSRF 与同源 Origin；会话数设上限并启用 V21 跨实例共享登录失败窗口限流（429，桶键仅 SHA-256 摘要，不存明文身份/口令）。
- 管理员与审批人使用独立 Cookie、独立会话映射与独立凭据（来自部署配置/环境变量）；管理员会话不得签发 `approver` token，审批人不得进入 Agent 管理路由。配置审批人时若启用非空 `RoleCatalog`，必须包含 `approver`。
- 控制台会话必须经 `ConsoleSessionStore`（生产为 V16 `agentx_console_session` JDBC 持久化）验证，支持多实例共享与注销全局失效；不得退回进程内会话映射作为生产默认。认证经 `ConsoleAuthProvider` 扩展点，本轮本地凭据适配器只读取部署配置，密码/令牌/提示词正文不得落库、日志或审计。
- 管理角色为 `platform_admin`/`workspace_admin`/`auditor`/`approver`（管理员配置中的 `approver` 仅是主体标记，不改变独立审批 Cookie/凭据边界）；旧单管理员缺省为 `platform_admin`。Agent 写操作需 `platform_admin` 或 `workspace_admin`，策略变更仅 `platform_admin`，审计员只读；前端隐藏按钮只是 UX，服务端必须按角色和 tenant/workspace 双重校验，越权 403、跨作用域 404。
- V16 `agentx_console_admin_audit` 只记录管理员/审批人、时间、tenant/workspace、固定动作、目标 ID 与结果；登录/登出及创建/草稿/发布/恢复/策略变更/核销接入审计，不得写入密码、Cookie、CSRF、API Key、提示词或请求正文。操作日志只读并走 keyset 分页。
- 调试 token 与审批人 token 均为短时 embed token（TTL 30–3600s 可配），只在前端组件内存中保存并在临近过期或 401 时自动续签；禁止写入 localStorage/sessionStorage；切换标签页或卸载组件时必须清理活跃 SSE 连接；所有模型/审批参数文本禁止当作 HTML 渲染。
- `AgentScopeRuntime` 通过 `ModelRegistry` 按 pinned `modelRef` 真实路由（支持 `dashscope` 与 `openai-compatible`；后者禁重定向、限响应体并屏蔽上游错误正文）；`agentx.agents.model-refs` 与 `agentx.agents.models.<ref>` 必须在启动时完整一致，缺 Key/未知 provider/缺引用均 fail-fast；未托管 Run 只用 `default`，缺失引用固定失败且禁止回退。provider 端点、base URL 与 API Key 绝不下发浏览器；`model.usage`/`model.cost` 记实际模型名。
- `agentx.runtime=contract` 与 `agentx.console.acceptance.enabled=true` 仅供本地验收，不是语言模型或生产接口。

### 8. 企业知识库与混合 Agentic RAG（v0.301，V18–V20）
- 检索隔离必须在单条 SQL Pre-Filter 中完成：`tenant_id`、`workspace_id`、`agentx_knowledge_base_role` 精确匹配、`kbIds`、`ACTIVE` 知识库、`READY` 文档、父子分块均 `enabled=TRUE`、`embedding_model/dimensions` 与 `content_sha256`；越权或禁用分块绝不进入 BM25/向量/RRF/Rerank。
- `knowledge_search` 只读取模型参数 `query`（忽略任何模型传入的 tenant/workspace/kbIds/roles）；`KnowledgeSearchToolProvider` 须从 `hostTools` 中排除以防双倍注册；策略包装必须保留 `RetrievalCitationSource`。
- 解析器须校验扩展名+MIME 匹配、大小/页数/行数/块数上限及 ZIP 炸弹/XXE/加密 PDF；失败仅存固定错误码，文档/分块正文绝不进入日志、审计或错误列。远程 Embedding/Rerank 客户端禁重定向、有界响应且屏蔽上游错误正文。
- 摄取 Worker 写分块必须使用带租约围栏的 `replaceChunksForWorker`，并在批量 Embedding 期间续租；知识库更新支持 `expectedRevision` 乐观锁（冲突 409）；`search-test` 角色经 `RoleCatalog` 校验；引用文本在控制台与 `<agentx-chat>` 中仅用 `textContent` 渲染。

## 9. 生产交付与运维加固（v0.302，V21–V22）

- 容器与部署：运行镜像必须非 root（UID 10001）、仅含 fat JAR 与控制台静态产物；`X-AgentX-Admin-Key` 仅服务端环境变量，不进入浏览器/反代/CORS。Compose 模板必填密钥缺失必须 fail-fast，数据库与实例只在内部网络，反代透传 `X-Forwarded-Proto`；`.env` 绝不提交真实密钥。
- 登录限流 V21：`agentx_console_login_rate_limit` 的计数只能条件 `UPDATE`/`INSERT` 原子完成，禁止 `SELECT ... FOR UPDATE`；桶键是来源类型 + 归一化用户名的 SHA-256，成功登录清桶，过期桶有界清理；默认 5 次/5 分钟，第 6 次 `429`。
- OIDC：`agentx.console.oidc.enabled=false` 默认关闭；`state`/`nonce`/`code_verifier` 服务端一次性存储并在验证前消费，禁止重放；ID Token/Access Token 仅内存验签与读 claim，绝不落库、写日志或下发浏览器；discovery/JWKS/token 客户端禁重定向、限响应体、设超时，JWKS 缓存且未知 kid 有界冷却刷新；只接受 RS256/ES256；角色映射启动与登录均按非空 `RoleCatalog` 校验；OIDC 只签发 ADMIN 会话，不得访问审批人路由或签发 `approver` token；`/console/api/auth/config` 只返回 `{localEnabled, oidcEnabled, oidcDisplayName}`。
- 投递健康 V22 与运维概览：`agentx_delivery_status` 只允许固定 channel/status/error enums 与时间戳/计数，绝不写 webhook URL、secret 或上游响应正文；`/console/api/operations/overview` 只能读，作用域只取服务端会话、忽略 query 覆盖，不返回 API Key/端点 URL/提示词或正文；告警 webhook 为全局通道，以固定 `*/*` 系统作用域记录并标记 `systemScoped`。
- PG `LISTEN/NOTIFY`：`agentx.events.pg-notify.enabled=false` 默认关闭；`NOTIFY agentx_run_event` 只传 `run_id`，必须与事件同事务提交，失败不影响事件落库；SSE 仍先读状态再读持久事件，通知只作提示；非 PG/断连/监听失败必须自动回退轮询且零丢事件。
- 嵌入 CSP：iframe 页使用外部 CSS/模块，组件样式用 Constructable Stylesheets；禁止内联 `<script>`/`<style>`、内联事件处理器、`eval`/`new Function`；严格 CSP（无 `unsafe-inline`/`unsafe-eval`）+ iframe `sandbox="allow-scripts allow-same-origin allow-forms"` 下 `securitypolicyviolation` 必须为 0；矩阵必须显式报告 Firefox 为 `passed`/`blocked`/`failed`，不得静默跳过或把 `blocked` 记为通过。
- 数据库只追加向前迁移（当前 **V22**）：V21 限流表、V22 投递状态表须在 `JdbcSchemaMigrator` 登记并在 `SchemaMigrationTest` 覆盖全新库与上一版本升级；`verify-postgres-backup-restore.ps1` 必须从 `pg_tables` 动态发现全部 `agentx_*` 表并断言覆盖 V1–V22 的 28 张必需表。

## 验证命令

```powershell
# 统一验收（推荐）
./scripts/verify-all.ps1 -Profile Local
./scripts/verify-all.ps1 -Profile Full

# 局部快速检查
mvn -pl agentx-core -am test
npm --prefix agentx-console test && npm --prefix agentx-console run typecheck && npm --prefix agentx-console run build
npm --prefix embed-sdk test && npm --prefix embed-sdk run typecheck
pwsh -NoProfile -File scripts/verify-all.tests.ps1
```

PostgreSQL 实库验收（`PostgresJdbcAcceptanceTest` / `PostgresServerApiAcceptanceTest`）默认在缺少 `AGENTX_PG_TEST_URL` 时跳过；涉及 JDBC、迁移或并发改动时须运行 `./scripts/verify-postgres.ps1`（或 `verify-all.ps1 -Profile Full`）。验收报告写入 `target/verification/<run>/`，禁止包含令牌、口令、提示词正文或原始工具参数。
