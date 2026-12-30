# AgentX Platform

一个从零搭建的、可嵌入任意系统、通过连接器接入业务系统的独立 Agent 平台（Java 17 · Spring Boot 4.1 · AgentScope 2.0.5）。它不依赖工作区中的 ERP 模块、`agent-standalone` 或 Spring AI 运行时，遵循**服务优先、同一内核、自托管与托管同源**原则。

> 当前版本：**`0.303.0-SNAPSHOT`**（schema **V24**）。阶段一（统一验收）、阶段三（Agent 配置与控制台 MVP）、阶段四核心（写执行台账与人工核销、跨重启审批恢复原型、多模型路由、多账号角色/持久会话/管理审计、策略版本化与 Agent 生命周期）、阶段五（OpenAI 兼容模型、Durable 审批 TTL 过期调度、企业知识库与混合 Agentic RAG）、阶段六（生产容器交付、跨实例登录限流、OIDC/SSO、投递健康与运维概览、PostgreSQL `LISTEN/NOTIFY` SSE 唤醒、严格 CSP/iframe sandbox 与 Firefox 矩阵）及阶段七（共享 OIDC 事务与 Login-CSRF 加固、PostgreSQL `LISTEN` 连接治理、跨库 `search_tokens`、可选 `pgvector`/`tsvector` 混合检索与 Docker Firefox 验收）已交付；真实业务试点（`wl95`）待外部环境就绪。

[路线图](docs/ROADMAP.md) · [下一轮任务清单](docs/NEXT_ITERATION.md) · [配置与运维参考](architecture/CONFIGURATION.md) · [公共 API](architecture/API.md) · [版本记录](CHANGELOG.md) · [开发约束](AGENTS.md)

## 核心能力概览

- **运行、租约与事件流**：多租户隔离（`tenant + workspace + externalUserId + agent`）；提交 Run 只入队（支持 `Idempotency-Key`），后台 worker 带租约与心跳执行；状态迁移与事件同事务落库，支持 SSE 订阅、`after` 增量回放、协作式取消与中断传播、有界成功轮次会话历史。
- **写操作审批与执行台账**：写工具强制经过审批门禁，支持独立审批人（四眼）、多人投票门槛（V10）、决定理由（V12）、跨 run 待办队列与批量决定；V14 写执行台账将审批与执行解耦（`approval_id` 唯一占用 `EXECUTING`，未知结果落 `UNKNOWN_OUTCOME` 禁止盲重试），支持受限对账查询与人工核销；V15 提供可选的跨重启审批恢复原型（默认关闭）。
- **连接器与凭据**：配置驱动 HTTP 只读（GET）/写连接器、受控 OpenAPI 3.0/3.1 JSON 导入、受控 Streamable HTTP MCP 客户端（白名单与手动/定时刷新）；支持宿主 `DelegatedCredentialProvider`、OAuth client-credentials（共享身份）及按用户 OAuth 授权码 + PKCE(S256) 加密连接（V8）。
- **权限、配额、成本与观测**：embed token 签名密钥轮换、admin key 轮换、可选角色目录、连接器角色门与分层访问策略（静态基线 + V17 动态版本快照，只收窄不放宽）；跨实例原子限流/token/成本配额（V6/V7）与按主体覆盖；工具调用生命周期审计、CSV/JSONL 导出与 SIEM webhook（手动/V9 调度）；即时运维指标、Prometheus 抓取、阈值告警 webhook 与成本汇总对账脚本。
- **多模型与管理控制台**：服务端多模型注册表（`dashscope` 与 `openai-compatible`）与按发布版本 `modelRef` 真实路由；V13 托管 Agent 草稿/不可变发布版本与 Run 版本固定；独立 `agentx-console/`（Vue 3 + TypeScript + Vite，默认关闭），支持多账号/多角色、V16 持久会话（`sha256` 摘要存储，多实例共享）、脱敏管理操作审计、策略版本、Agent 归档/恢复、知识库治理/检索测试/绑定、调试对话及独立审批核销页面。
- **企业知识库与混合 Agentic RAG**：独立纯 Java 模块 `agentx-knowledge`（默认 `agentx.knowledge.enabled=false`）与 V18–V20 schema；支持 PDF/DOCX/MD/TXT/CSV/JSON 六类格式受控解析、父子结构化分块与租约式异步摄取；SQL Pre-Filter 强制执行租户/工作区/角色/`kbIds`/`ACTIVE`/`READY`/父子启用态隔离，经 BM25 + 向量 + RRF + 可选 Rerank 输出带预算父块上下文；以内置只读工具 `knowledge_search` 接入托管 Agent 并输出可核查引用事件（前端 `textContent` 安全渲染）。
- **嵌入体验**：零运行时依赖的浏览器 ES module SDK、`<agentx-chat>` Web Component（light/dark/auto 主题、会话续接、AbortSignal、键盘/IME 保护与基础可访问性语义）及 `agentx-frame.html` / `attachAgentXFrame` iframe helper。
- **生产交付与企业级加固（v0.302）**：多阶段非 root `Dockerfile`、PostgreSQL 16 + 双实例 + Caddy TLS 反代的 `deploy/docker-compose.prod.yml`（必填密钥 fail-fast、内部网络隔离）；V21 跨实例共享登录失败限流（SHA-256 桶键，不存明文身份/口令）；标准 OIDC Authorization Code + PKCE S256 + RS256/ES256 JWKS 控制台登录（可配置 claim/角色映射、本地口令并存或独占切换）；V22 SIEM/告警通道投递健康留痕（仅固定状态/错误码，不含 URL/密钥/响应正文）与只读运维概览页；可选 PostgreSQL `LISTEN/NOTIFY` SSE 唤醒（默认关闭、只传 `run_id`、断连或 SQLite/H2 自动回退轮询）。
- **嵌入安全与跨引擎**：iframe 页改为外部 CSS/模块，`<agentx-chat>` 使用 Constructable Stylesheets；浏览器验收在严格 CSP（无 `unsafe-inline`/`unsafe-eval`）+ iframe `sandbox="allow-scripts allow-same-origin allow-forms"` 下断言 `securitypolicyviolation` 为 0；矩阵支持本机 `-FirefoxPath` 或 Docker 化 `-UseDockerFirefox`，并显式区分 `passed`/`blocked`/`failed`，补充键盘/焦点/Escape/IME/ARIA 回归。
- **无状态 OIDC、混合检索与 Firefox 验收（v0.303）**：V23 `agentx_oidc_auth_state` 将待完成授权事务迁入共享数据库（仅存 state/浏览器绑定摘要，原子消费、无粘滞会话），登录下发 `HttpOnly` + `SameSite=Lax` 绑定 Cookie 防御 Login-CSRF，回调强制校验并在每次回调后清除；多受众 `aud` 强制 `azp == client-id`，`agentx.console.oidc.connect-timeout-ms` 正确接入连接超时；`PgRunEventListener` 改用专用非池化连接、停机执行 `UNLISTEN`。V24 为 `agentx_knowledge_chunk_index` 追加跨库 `search_tokens`，并新增可选 `agentx.knowledge.index.mode=pgvector`（PostgreSQL `vector`/HNSW 余弦 + `tsvector`/GIN，两路均单条 SQL 全谓词 Pre-Filter，非 PostgreSQL/缺扩展/维度不匹配启动 fail-fast）；默认 `jdbc` 行为不变。浏览器矩阵新增 `-UseDockerFirefox`/`-FirefoxImage`（容器内无头 Firefox + Marionette，经 `host.docker.internal` 访问宿主验收服务与 API，不落任何密钥），无本机 Firefox 也能得到真实 `firefox=passed`；`-FirefoxPath` 显式缺失仍为 `blocked`，不会被 Docker 静默替换。
- **统一验收体系**：`scripts/verify-all.ps1 -Profile Local|Full` 单次打包并校验 JAR SHA-256，串起 Maven 默认测试、SDK/控制台检查、Node 宿主、PostgreSQL 16 实库与全表备份恢复演练、官方 MCP SDK 对端、管理观测、含严格 CSP 的浏览器矩阵与真实浏览器控制台 E2E，生成脱敏 JSON/Markdown 报告；Full 可用 `-UseDockerFirefox`（可选 `-FirefoxImage`）透传到矩阵；`verify-docker-compose.ps1` 与 `verify-load-benchmark.ps1` 分别覆盖容器拓扑与双实例性能基准（基准支持 `-IndexMode jdbc|pgvector`）。

> 完整逐版本演进与历史验收批次记录已统一收归 [CHANGELOG.md](CHANGELOG.md)。

## 当前边界

以下能力刻意未在本基线实现，勿误用为生产承诺：

- **Durable 审批恢复默认关闭**：`agentx.approval.durable-resume=false`；启用后配套 `ApprovalExpiryWorker` 执行 TTL 过期与孤立 checkpoint 清理（`agentx.approval.expiry-check-interval-ms`），恢复路径仍只续执行已批准写步骤并返回固定安全摘要（不重放整轮 ReAct）。
- **多模型支持 `dashscope` 与 `openai-compatible`**：密钥通过服务端 `api-key-env` 提供，无按租户密钥隔离、A/B 分流或模型评测。
- **OIDC 范围**：控制台管理员 OIDC/SSO 为可选能力（默认关闭）；待完成的授权事务自 v0.303 起保存在 V23 共享表（`state`/浏览器绑定只存 SHA-256 摘要），多实例无需粘滞会话，登录绑定 Cookie 防 Login-CSRF，多受众 `aud` 校验 `azp`；不含在线用户目录、自助注册或 IdP 管理 API。独立审批人仍使用隔离的部署配置凭据与 Cookie，不接受 OIDC 管理员会话代签。
- **真实外部试点待启动**：`AX-004`/`AX-009`（`wl95` 测试接口、最小权限账号、委派方案与真实模型 Key）待外部条件就绪；官方 MCP SDK 验收为本地回环对端。
- **数据与迁移**：默认 SQLite 仅用于本地开发，生产应使用 PostgreSQL；迁移仅支持向前（V1–V24）与 SHA-256 校验，无 down migration；事件分发默认仍为数据库轮询，`agentx.events.pg-notify.enabled=true` 时可选启用 PostgreSQL `LISTEN/NOTIFY`（专用非池化连接，停机 `UNLISTEN`，仅作延迟优化并在失败时自动回退）。知识库默认 `agentx.knowledge.index.mode=jdbc`；`pgvector` 仅显式启用且要求 PostgreSQL + `vector` 扩展，缺失时启动 fail-fast。
- **暂不纳入范围**：`wl95` 真实业务试点（待外部测试环境/OpenAPI/最小权限账号/真实模型 Key）、远程/OCR 文档解析器、跨会话长期记忆、顺序多级审批链与自动补偿、完整计费/账单结算、多 Agent 编排、Safari 矩阵（Firefox 可本机或通过 `-UseDockerFirefox` 运行，无本机且未启用时矩阵明确标记 `blocked`）。

## 目录与模块依赖

```text
agentx-platform/
├── agentx-protocol/            公共 wire contract；无框架依赖
├── agentx-core/                领域模型、应用服务与端口；零 Spring/HTTP 依赖
├── agentx-knowledge/           纯 Java 文档解析、父子分块、混合检索与知识库工具
├── agentx-persistence-jdbc/    JDBC 适配器、事务化 RunStore 与 V1–V24 迁移
├── agentx-connector-http/      配置驱动 HTTP 与 OpenAPI 只读/写连接器
├── agentx-connector-mcp/       受控 Streamable HTTP MCP 客户端
├── agentx-runtime-agentscope/  AgentScope Java 适配器与 ModelRegistry
├── agentx-server/              Spring MVC HTTP 适配器、认证/会话与 Worker
├── agentx-console/             Vue 3 + TypeScript + Vite 管理控制台及 E2E
├── embed-sdk/                  零依赖浏览器 SDK、Web Component 与 iframe helper
├── scripts/                    统一验收入口与专项验收/对账脚本
├── architecture/               ADR、API 契约、配置参考与验收手册
├── deploy/                     生产 Compose 模板、Caddy 反代、环境变量模板与部署文档
├── Dockerfile                  多阶段非 root 运行镜像（含健康检查）
├── docs/                       路线图、下一轮任务清单与历史归档
├── CHANGELOG.md                完整版本记录
└── AGENTS.md                   开发约束与不可违背边界
```

依赖只能指向内侧：`agentx-server` → `agentx-persistence-jdbc` / `agentx-runtime-agentscope` / `agentx-connector-*` → `agentx-core` → `agentx-protocol`。

四条核心原则：**服务优先，薄嵌入**；**同一内核，两种部署**；**公共协议稳定，框架可替换**；**授权在工具执行前完成**。

## 快速开始

### 1. 启动服务端（默认 Echo + SQLite）

要求 Java 17+、Maven 3.9+：

```powershell
cd agentx-platform
$env:AGENTX_SIGNING_SECRET = "<random-secret-at-least-32-bytes>"
$env:AGENTX_ADMIN_KEY = "<random-admin-key-at-least-24-chars>"

mvn -pl agentx-server -am package -DskipTests
java -jar agentx-server\target\agentx-server-0.303.0-SNAPSHOT.jar
```

切换到 PostgreSQL（生产目标）只需设置：

```powershell
$env:AGENTX_DB_URL = "jdbc:postgresql://<host>:5432/agentx"
$env:AGENTX_DB_USER = "<db-user>"
$env:AGENTX_DB_PASSWORD = "<db-password>"
```

### 2. 启用管理控制台（可选，默认关闭）

要求 Node 22+。更多多账号、角色与持久会话说明见 [agentx-console/README.md](agentx-console/README.md) 与 [配置参考](architecture/CONFIGURATION.md#15-管理控制台多账号角色与持久会话)：

```powershell
npm --prefix agentx-console ci && npm --prefix agentx-console run build
$env:AGENTX_CONSOLE_ENABLED = 'true'
$env:AGENTX_CONSOLE_STATIC_DIR = (Join-Path (Get-Location) 'agentx-console\dist')
$env:AGENTX_CONSOLE_ADMIN_USERNAME = 'pilot-admin'
$env:AGENTX_CONSOLE_ADMIN_PASSWORD = '<random-password-at-least-12-chars>'
$env:AGENTX_CONSOLE_TENANT_ID = 'tenant-local'
$env:AGENTX_CONSOLE_WORKSPACE_ID = 'workspace-local'
# 浏览器访问 http://127.0.0.1:8080/console/
```

### 3. 最小 API 链路（Echo）

```bash
# 1) 宿主后端换取短时 embed token（不要把 Admin Key 交给浏览器）
curl -X POST http://localhost:8080/v1/embed-tokens \
  -H "X-AgentX-Admin-Key: $AGENTX_ADMIN_KEY" \
  -H "Content-Type: application/json" \
  -d '{"tenantId":"tenant-a","workspaceId":"workspace-1","externalUserId":"alice","agentId":"agent-1","ttlSeconds":900}'

# 2) 创建会话并发起运行
curl -X POST http://localhost:8080/v1/sessions \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"title":"第一个会话"}'

curl -X POST http://localhost:8080/v1/sessions/<sessionId>/runs \
  -H "Authorization: Bearer $TOKEN" -H "Idempotency-Key: hello-001" \
  -H "Content-Type: application/json" -d '{"message":"hello"}'

# 3) 订阅 SSE 事件流
curl -N "http://localhost:8080/v1/runs/<runId>/events/stream?after=0" \
  -H "Authorization: Bearer $TOKEN" -H "Accept: text/event-stream"
```

## 统一验收与测试

```powershell
# Local：Maven package + 默认测试 + SDK/控制台检查 + Node 宿主
./scripts/verify-all.ps1 -Profile Local

# Full：Local + PostgreSQL 16 + 全表备份恢复演练 + 官方 MCP SDK 对端 + 管理观测 + 含严格 CSP 的 Edge/Chrome 矩阵 + 控制台 E2E
./scripts/verify-all.ps1 -Profile Full

# Full 且无本机 Firefox：在 Docker 中运行 Firefox（可选自定义镜像）
./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox
# ./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox -FirefoxImage agentx-firefox-esr:bookworm

# 生产交付专项（Docker 环境）
./scripts/verify-docker-compose.ps1
./scripts/verify-postgres-backup-restore.ps1
./scripts/verify-load-benchmark.ps1
./scripts/verify-load-benchmark.ps1 -IndexMode pgvector

# 浏览器矩阵（Edge/Chrome 必需；Firefox 缺失显式 blocked）
./scripts/verify-browser-embed-acceptance-matrix.ps1
./scripts/verify-browser-embed-acceptance-matrix.ps1 -UseDockerFirefox

# 验收入口脚本自测
pwsh -NoProfile -File scripts/verify-all.tests.ps1

# 局部快速检查
mvn -pl agentx-core -am test
npm --prefix agentx-console test && npm --prefix agentx-console run typecheck && npm --prefix agentx-console run build
npm --prefix embed-sdk test && npm --prefix embed-sdk run typecheck
```

- 每次运行在 `target/verification/<run>/` 生成脱敏的 `report.json`、`summary.md` 与分步日志；退出码 `0` 通过、`1` 失败、`2` 缺环境阻塞（`BLOCKED`）。
- 若 PATH 上的 `node` 低于 22，传 `-NodePath` 或设置 `AGENTX_NODE_PATH`；Maven 仓库受限时可传 `-MavenSettings` / `-MavenRepoLocal`。
- v0.303 最终验收证据：`f84e9ac` 上 `./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox`
  得到 **PASSED 14/14（exit 0，`workspaceDirty=false`，`0.303.0-SNAPSHOT`）**，报告
  `target/verification/20261230-012502-4504b149/summary.md`；Maven 本地 191 项（2 个 PG 门控跳过）、
  PostgreSQL 16 实库、控制台 Vitest **47/47**、`embed-sdk` 与 Node 宿主、**29** 张 `agentx_*` 表
  备份恢复（schema V24，可选 `agentx_knowledge_chunk_pgvector` 存在时核对）、MCP SDK、管理观测、
  控制台 E2E 全绿；浏览器矩阵 `BROWSER MATRIX STATUS: edge=passed chrome=passed firefox=passed`
  （每浏览器 `baseline`/`strict-csp`，`cspViolations=0`、`a11ySemantics=true`；Firefox 在
  `agentx-firefox-esr:bookworm` 容器运行，摘要 `target/browser-acceptance-matrix-summary.json`）。
  `verify-docker-compose.ps1` **30/30** 通过（含无粘滞跨双实例 OIDC，
  `target/verification/docker/20261230-013248-9b4184a7/summary.md`）；`pgvector` 基准
  `target/verification/20261230T013534Z-fde20322/benchmark.md` 尾部召回/候选覆盖 **100%**、
  `errorRate=0 (0/206)`，`jdbc` 基线 `target/verification/20261230T013837Z-a74903fa/benchmark.md`
  容量覆盖 **44.6%**、尾部召回 **0%**；`verify-all.tests.ps1` **5/5**。
  v0.302 最终 Full 记录保留为历史：
  `0a80119` 上 14/14 步骤全绿（Maven 500、控制台 47、SDK 41、28 张表/schema V22、
  Edge/Chrome `passed`、Firefox 本机未安装显式 `blocked`），报告
  `target/verification/20261229-110830-301adac1/summary.md`。

## 文档索引

| 文档 | 内容 |
| --- | --- |
| [architecture/CONFIGURATION.md](architecture/CONFIGURATION.md) | 模型、配额、成本、指标/告警、HTTP/OpenAPI/MCP、OAuth、策略、审批、SIEM、CORS、备份演练、OIDC、运维概览、PG `LISTEN/NOTIFY`、严格 CSP、`pgvector` 混合检索与 Docker Firefox 详细配置 |
| [architecture/API.md](architecture/API.md) | 公共 `/v1` 与控制台 `/console/api` 接口语义 |
| [architecture/0035-acceptance-runbook.md](architecture/0035-acceptance-runbook.md) | 验收运行手册与历史真实环境验收记录 |
| [ADR 0299](architecture/0299-agent-configuration-and-console.md) / [0300](architecture/0300-durable-approval-resume.md) / [0301](architecture/0301-multi-model-routing.md) / [0302](architecture/0302-console-rbac-sessions-audit.md) / [0303](architecture/0303-policy-versioning-and-agent-lifecycle.md) / [0304](architecture/0304-knowledge-base-and-hybrid-rag.md) / [0305](architecture/0305-production-delivery-oidc-and-ops.md) / [0306](architecture/0306-stateless-oidc-and-pgvector-hybrid-search.md) | 托管 Agent/控制台、写台账与 durable 原型、多模型路由、多角色持久会话审计、策略版本与生命周期、知识库与混合 RAG、生产交付/OIDC/运维加固、无状态 OIDC/pgvector 混合检索/Firefox 验收设计取舍 |
| [CHANGELOG.md](CHANGELOG.md) | 完整逐版本里程碑与发布记录（v0.12–v0.303） |
| [AGENTS.md](AGENTS.md) / [CONSTRAINTS_ARCHIVE.md](architecture/CONSTRAINTS_ARCHIVE.md) | 精简开发约束与完整历史约束归档 |
| [docs/ROADMAP.md](docs/ROADMAP.md) / [docs/NEXT_ITERATION.md](docs/NEXT_ITERATION.md) | 六阶段路线图与当前迭代任务清单 |
