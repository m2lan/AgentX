# AgentX Platform 开发约束

本目录是从零构建的独立平台，不属于根目录的 ERP + Spring AI 项目。不要将 `wl95/`、`agent-standalone/` 的类、模型、装配或数据库表复制进来。

> 历史细则（v0.12–v0.298 第 1–6 节、v0.299–v0.303 第 7–9 节、V24 详版）已无损归档至 [architecture/CONSTRAINTS_ARCHIVE.md](architecture/CONSTRAINTS_ARCHIVE.md)。本文件保留模块边界、核心不变量与 v0.303/V24 约束，体积上限 **15360 字节**。

## 模块规则

- `agentx-protocol`：公共 wire contract，无 Spring、模型 SDK 或运行时依赖。
- `agentx-core`：领域、应用服务、端口。不得依赖 HTTP、Spring、AgentScope 或模型客户端。
- `agentx-knowledge`：纯 Java 知识库解析、父子分块、混合检索与 `knowledge_search` 工具；只依赖协议/核心、Jackson、PDFBox 与 POI，严禁依赖 Spring 或 AgentScope。
- `agentx-server`：HTTP 适配器、认证/会话与装配；业务规则不要写进 Controller。
- `agentx-persistence-jdbc`：数据库适配器；状态迁移与事件的原子性在此模块内完成，不要拆回服务层各自写库。
- `agentx-runtime-agentscope`：只把 AgentScope 事件适配成 `AgentRuntime`/`RuntimeOutput`。AgentScope、Spring 类型不得进入核心或协议；每轮运行创建新 `ReActAgent`，不要跨租户或跨 run 共享携带会话状态的 Agent 实例。
- `agentx-connector-http`：配置驱动的 HTTP 连接器（只读 `HttpReadOnlyTool` 仅 GET；写工具 `HttpWriteTool` 实现 `WriteTool`，支持显式 POST/PUT/PATCH/DELETE），不依赖 Spring/AgentScope。禁止模型控制 host、method、任意 header、重定向或响应正文上限；只读配置禁止加 `method` 开关。
- `agentx-connector-mcp`：配置驱动的受控 Streamable HTTP MCP 客户端，只依赖协议/核心、JDK HttpClient 和 Jackson，不依赖 Spring/AgentScope。只做显式白名单工具到 `ReadOnlyTool`/`WriteTool` 的映射；只读分类只来自管理员 `read-only-tools`，忽略服务器 `annotations.readOnlyHint`。
- `agentx-console`：独立试点管理控制台（Vue 3 + TypeScript + Vite，自写组件），产物由服务端从 `agentx.console.static-dir` 同源提供；默认关闭。
- `embed-sdk`：零运行时依赖的浏览器 ES module SDK、`<agentx-chat>` Web Component 与 iframe 嵌入页/host helper；只依赖公开 `/v1` 接口与短时 embed token。
- 后续扩展模块（如 `agentx-connector-sdk`、运行时适配器）只能依赖协议/核心，反向依赖禁止。

## 早期核心不变量（v0.12–v0.298 细则已归档）

> 第 1–6 节完整原文见归档附录；以下为摘要，冲突时以归档原文为准。

- 归属/作用域只取服务端主体，未知/越界 404；公共响应仅平台类型；不写真实密钥；token 支持 key 轮换，`approver`/`auditor`/连接器 `allowed-roles` 仅宿主签发（≤16）且经 `RoleCatalog` 校验；CORS 仅精确 origin 白名单、禁 `X-AgentX-Admin-Key`。
- 运行与工具：Run 只入队、worker 经 `claimForExecution`/`executeClaimed`，状态迁移经 `RunStore` 同事务写事件并带 lease fencing；SSE 先读状态再读事件、不切片假流式；工具仅经 provider 在认证 run 内授权，HTTP/OpenAPI/MCP 必带 `allowed-tenants`、禁重定向/上游错误正文，访问策略 deny 优先且 fail-closed；写工具仅 `ToolApprovalGate` 返回 `APPROVED` 才执行，审批/写台账/核销遵循四眼、投票、V14/V15 与人工核销 `UNKNOWN_OUTCOME`，绝不自动重试。
- 配额、审计与存储：配额/成本按服务端主体 epoch 窗口跨实例原子累计，usage/cost 仅数值与模型标识；审计仅 `auditor` 7 字段并防 CSV 公式注入，SIEM 经 V9 游标租约至少一次；分页稳定全序 + keyset、禁 offset；默认 SQLite、H2 仅内存测试、生产 PostgreSQL；禁无条件 `SELECT ... FOR UPDATE`，只追加迁移并登记（V11 SHA-256 不匹配拒启动）。

## 当前版本不变量（v0.299–v0.303，V16–V24）

### 托管 Agent、控制台与模型路由
- 托管 Agent 归属 `(tenant_id, workspace_id, agent_id)`；作用域只来自服务端控制台会话。草稿按 `revision` 条件 UPDATE（冲突 409）；发布单事务校验修订与只读工具绑定并原子分配版本（并发最多成功一次）；已发布版本不可变，回退用复制旧版本到新草稿再发布。
- `agentx_run.agent_version` 入队时固定，Worker 按不可变版本执行；已托管未发布 Agent 起始固定 `409` 失败关闭，禁止回退全局配置；旧 Run（null）与未托管 Agent 保持兼容；版本缺失 Run 固定失败。Agent 编辑器/发布只绑定只读目录工具，`ManagedAgentReadOnlyTools` 在 provider/allowlist/角色门/访问策略后取交集；写工具仍走 `WriteToolProvider` 与审批。
- V17 Agent `status` 为 `ACTIVE`/`ARCHIVED`；归档仅阻止新建 Run（固定 `409 Agent is archived`），不得物理删除 Agent/版本，历史 Run/版本/审计只读；归档/恢复需写权限、二次确认与审计；旧已固定版本 Run 仍按原版本执行。
- 控制台默认 `agentx.console.enabled=false`；`/console/api/**` 与 admin-key `/v1/admin/**` 完全隔离，不接受也不下发 `X-AgentX-Admin-Key`。会话 Cookie HttpOnly、SameSite=Strict、Path=/console（HTTPS 或强制时 Secure）；写请求校验 CSRF 与同源 Origin；会话数设上限；V21 跨实例登录失败窗口限流（默认 5 次/5 分钟，第 6 次 `429`，桶键仅 SHA-256）。
- 管理员与审批人使用独立 Cookie、独立会话映射与独立凭据（部署配置/环境变量）；管理员会话不得签发 `approver` token，审批人不得进入 Agent 管理路由；配置审批人时非空 `RoleCatalog` 必须包含 `approver`。
- 控制台会话必须经 `ConsoleSessionStore`（生产为 V16 `agentx_console_session` JDBC 持久化）验证，支持多实例共享与注销全局失效，不得退回进程内映射；认证经 `ConsoleAuthProvider`，本地凭据适配器只读部署配置，密码/令牌/提示词正文不得落库、日志或审计。
- 管理角色 `platform_admin`/`workspace_admin`/`auditor`/`approver`（管理员配置 `approver` 仅是主体标记，不改变审批 Cookie/凭据边界）；旧单管理员缺省 `platform_admin`。Agent 写操作需 `platform_admin`/`workspace_admin`，策略变更仅 `platform_admin`，审计员只读；前端隐藏按钮只是 UX，服务端按角色与 tenant/workspace 双重校验，越权 403、跨作用域 404。
- V16 `agentx_console_admin_audit` 只记录管理员/审批人、时间、tenant/workspace、固定动作、目标 ID 与结果；登录/登出及创建/草稿/发布/恢复/策略变更/核销接入审计，不写密码、Cookie、CSRF、API Key、提示词或请求正文；操作日志只读并 keyset 分页。
- 调试/审批人 token 为短时 embed token（TTL 30–3600s），只在前端内存保存并在临近过期或 401 时自动续签；禁止写入 localStorage/sessionStorage；切标签页或卸载组件须清理活跃 SSE；模型/审批参数文本禁止当 HTML 渲染。
- `AgentScopeRuntime` 通过 `ModelRegistry` 按 pinned `modelRef` 路由（`dashscope` 与 `openai-compatible`；后者禁重定向、限响应体并屏蔽上游错误正文）；`agentx.agents.model-refs` 与 `models.<ref>` 启动时完整一致，缺 Key/未知 provider/缺引用均 fail-fast；未托管 Run 只用 `default`，缺失引用固定失败且禁回退；provider 端点/base URL/API Key 绝不下发浏览器；`model.usage`/`model.cost` 记实际模型名。
- `agentx.runtime=contract` 与 `agentx.console.acceptance.enabled=true` 仅供本地验收，不是语言模型或生产接口。

### 知识库与 V24 pgvector 混合检索
- 检索隔离必须在单条 SQL Pre-Filter 中完成：`tenant_id`、`workspace_id`、`agentx_knowledge_base_role` 精确匹配、`kbIds`、`ACTIVE` 知识库、`READY` 文档、父子分块均 `enabled=TRUE`、`embedding_model/dimensions` 与 `content_sha256`；越权或禁用分块绝不进入 BM25/向量/RRF/Rerank。
- V24 仅追加 `search_tokens TEXT`，内容为 `KnowledgeTokenizer` 产出的空格分词（由 term counts 确定派生），不得混入敏感元信息或超出分词的内容；默认 `agentx.knowledge.index.mode=jdbc` 与 SQLite/H2 行为零回归、不依赖 `vector` 扩展。
- 可选 `mode=pgvector`：启动校验为 PostgreSQL、`vector` 扩展可用、`dimensions` > 0 且等于 `EmbeddingClient.dimensions()`，否则 **fail-fast**，禁静默回退 `jdbc`；初始化 `agentx_knowledge_chunk_pgvector (chunk_id PK, embedding vector(N))` + HNSW 余弦索引与 `to_tsvector('simple', COALESCE(search_tokens,''))` GIN 索引。
- pgvector 向量 Top-K（`<=>`，支持 `hnsw.iterative_scan`/ef 参数与高选择度精确扫描兜底）与全文 Top-K（`ts_rank_cd` + `@@`）各自在**单条 SQL** 中强制全部安全谓词后排序，仅返回授权候选并集交 `KnowledgeHybridSearcher` 做 RRF、可选 Rerank 与父块预算裁剪；`to_tsvector` 仅作用于 `search_tokens`，错误/日志不输出查询正文或分块内容；写入/重索引同步更新 `search_tokens` 与 pgvector 行。
- `knowledge_search` 只读取模型参数 `query`（忽略模型传入的 tenant/workspace/kbIds/roles）；`KnowledgeSearchToolProvider` 须从 `hostTools` 排除防双倍注册；策略包装保留 `RetrievalCitationSource`。
- 解析器校验扩展名+MIME 匹配、大小/页数/行数/块数上限及 ZIP 炸弹/XXE/加密 PDF；失败仅存固定错误码，文档/分块正文不进日志、审计或错误列。远程 Embedding/Rerank 客户端禁重定向、有界响应并屏蔽上游错误正文。
- 摄取 Worker 写分块必须用带租约围栏的 `replaceChunksForWorker`，批量 Embedding 期间续租；知识库更新支持 `expectedRevision` 乐观锁（冲突 409）；`search-test` 角色经 `RoleCatalog` 校验；引用文本在控制台与 `<agentx-chat>` 仅用 `textContent` 渲染。

### 生产交付、OIDC 与迁移
- 容器与部署：运行镜像必须非 root（UID 10001）、仅含 fat JAR 与控制台静态产物；`X-AgentX-Admin-Key` 仅服务端环境变量，不进入浏览器/反代/CORS；Compose 模板必填密钥缺失 fail-fast，数据库与实例只在内部网络，反代透传 `X-Forwarded-Proto`；`.env` 绝不提交真实密钥。
- 登录限流 V21：`agentx_console_login_rate_limit` 计数只能条件 `UPDATE`/`INSERT` 原子完成，禁 `SELECT ... FOR UPDATE`；桶键为来源类型 + 归一化用户名 SHA-256，成功登录清桶，过期桶有界清理。
- OIDC：`agentx.console.oidc.enabled=false` 默认关闭；待完成 `state`/`nonce`/`code_verifier` 存 V23 `agentx_oidc_auth_state`（生产 `JdbcOidcAuthStateStore` 跨实例共享，`InMemoryOidcAuthStateStore` 仅单测），只落 `state_sha256`/`browser_binding_sha256` 等摘要，绝不落明文 state 或 token；回调先按 state 哈希原子消费（无 `SELECT ... FOR UPDATE`，条件 DELETE 校验影响行数）再校验过期与绑定；`/oidc/login` 下发短时 HttpOnly + SameSite=Lax + Path=/console/api/auth/oidc（HTTPS/强制时 Secure）绑定 Cookie，回调常量时间校验并总是清除，缺失/错误绑定 401 且状态已消费；`error` 回调仅绑定有效时消费状态并 401；多受众 `aud` 必须 `azp` 等于 `client-id`；ID/Access Token 仅内存验签读取，绝不落库/写日志/下发浏览器；discovery/JWKS/token 禁重定向、限响应体、分别接线 `connect-timeout-ms` 与 `request-timeout-ms`，JWKS 缓存且未知 kid 有界冷却刷新；只接受 RS256/ES256；角色映射按非空 `RoleCatalog` 校验；OIDC 只签发 ADMIN 会话，不得访问审批人路由或签发 `approver` token；`/console/api/auth/config` 只返回 `{localEnabled, oidcEnabled, oidcDisplayName}`。
- 投递健康 V22 与运维概览：`agentx_delivery_status` 只允许固定 channel/status/error enums 与时间戳/计数，绝不写 webhook URL、secret 或上游响应正文；`/console/api/operations/overview` 只读，作用域只取服务端会话、忽略 query 覆盖，不返回 API Key/端点 URL/提示词或正文；告警 webhook 为全局通道，以固定 `*/*` 系统作用域记录并标记 `systemScoped`。
- PG `LISTEN/NOTIFY`：`agentx.events.pg-notify.enabled=false` 默认关闭；每实例仅一条独立非池化直连（Hikari 配置经 `DriverManager` 直连，不长期占用业务连接池）与一个守护线程；非 PG/禁用只轮询；`NOTIFY agentx_run_event` 只传 `run_id`，必须与事件同事务提交，失败不影响事件落库；SSE 仍先读状态再读持久事件；断连有界指数退避重连并重新 `LISTEN`，正常 `stop()` 先 `UNLISTEN` 再关闭并 join/interrupt，失败自动回退轮询且零丢事件。
- 嵌入 CSP 与 Firefox 验收：iframe 页用外部 CSS/模块，组件样式用 Constructable Stylesheets；禁止内联 `<script>`/`<style>`、内联事件处理器、`eval`/`new Function`；严格 CSP（无 `unsafe-inline`/`unsafe-eval`）+ iframe `sandbox="allow-scripts allow-same-origin allow-forms"` 下 `securitypolicyviolation=0`、`a11ySemantics=true`；矩阵（`edge`/`chrome` 必需，`firefox` 显式）必须报告 Firefox 为 `passed`/`blocked`/`failed`，未检测到本机 Firefox 且未启用 `-UseDockerFirefox` 时仍显式 `blocked`，不得静默跳过或把 `blocked` 记为通过；`-UseDockerFirefox` 用容器内无头 Firefox + Marionette 访问宿主机验收服务，容器/镜像不可用判 `failed`，显式缺失 `-FirefoxPath` 不被 Docker 替代。
- 数据库只追加向前迁移（当前 **V24**）：V21 限流表、V22 投递状态表、V23 `agentx_oidc_auth_state`、V24 `search_tokens` 须在 `JdbcSchemaMigrator` 登记并在 `SchemaMigrationTest` 覆盖全新库与最近旧版本升级；`verify-postgres-backup-restore.ps1` 必须从 `pg_tables` 动态发现全部 `agentx_*` 表并断言覆盖 V1–V24 的 **29 张必需核心表**（含 `agentx_oidc_auth_state`）；`pgvector` 启用时一并核对 `agentx_knowledge_chunk_pgvector` 行数。

## 验证命令

```powershell
# 统一验收
./scripts/verify-all.ps1 -Profile Local
./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox

# v0.303 专项门禁
./scripts/verify-docker-compose.ps1
./scripts/verify-postgres-backup-restore.ps1
./scripts/verify-load-benchmark.ps1 -IndexMode pgvector
./scripts/verify-browser-embed-acceptance-matrix.ps1 -UseDockerFirefox

# 局部快速检查
mvn -pl agentx-core -am test
npm --prefix agentx-console test && npm --prefix agentx-console run typecheck && npm --prefix agentx-console run build
npm --prefix embed-sdk test && npm --prefix embed-sdk run typecheck
pwsh -NoProfile -File scripts/verify-all.tests.ps1
```

PostgreSQL 实库验收缺 `AGENTX_PG_TEST_URL` 时跳过；涉及 JDBC/迁移/并发改动须运行 `verify-postgres.ps1`；`PgVectorKnowledgeSearchIndexTest` 另需 pgvector 扩展。报告写入 `target/verification/<run>/`，禁止包含令牌、口令、提示词正文或原始工具参数。
