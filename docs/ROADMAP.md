# AgentX Platform 项目评估与开发路线图

评估日期 2026-12-28（更新 2026-12-30）· 阶段一、阶段三 MVP、阶段四核心（v0.300）、阶段五（v0.301）、阶段六（v0.302）与阶段七（v0.303）已完成

**基线版本：`0.303.0-SNAPSHOT`（schema V24，`f84e9ac`）。** 历史归档：[v0.299](iterations/v0.299-engineering-and-console.md) · [v0.300](iterations/v0.300-phase4-governance.md) · [v0.301](iterations/v0.301-knowledge-rag.md) · [v0.302](iterations/v0.302-production-delivery.md) · [v0.303](iterations/v0.303-stateless-oidc-pgvector-delivery.md)。阶段七 · 大规模混合检索与多实例无状态闭环（v0.303，选项 A）已交付并验收：V23 共享 OIDC 事务与 Login-CSRF/`azp`/连接超时加固、PG `LISTEN` 连接治理、V24 `search_tokens` + 可选 `pgvector`/`tsvector` SQL Pre-Filter（11.2k 子块尾部目标 100% 召回）、Docker 化 Firefox `passed` 与 Full 全量门禁。因 `wl95` 测试环境尚未就绪，阶段二继续暂挂；远程文档解析器 SPI 与业务试点按需独立排期。

## 1. 项目定位与架构

AgentX Platform 是可独立部署的通用 Agent 服务。宿主通过 HTTP、SSE、JS SDK、Web Component 或 iframe 接入，自托管和托管部署共用内核。`wl95` 和 `wl95-admin-ui` 可作为未来的首个业务试点。平台与工作区的 `agent-standalone`、Spring AI、RuoYi 保持独立，不复制宿主的类、表或装配逻辑。

当前技术基线为 Java 17、Spring Boot 4.1.0、AgentScope 2.0.5。本地默认 Echo 和 SQLite，真实模型按配置启用，生产数据库目标为 PostgreSQL。

| 模块 | 已有职责 | 后续开发应保持的边界 |
| --- | --- | --- |
| [agentx-protocol](../agentx-protocol/) | 对外请求、响应、事件与引文 DTO | 保持 `/v1` 兼容，公共类型不含框架对象 |
| [agentx-core](../agentx-core/) | 会话、Run、工具、审批、配额、审计、知识库等领域服务和端口 | 业务规则集中在核心，不依赖 Spring、HTTP 或模型 SDK |
| [agentx-knowledge](../agentx-knowledge/) | 纯 Java 文档解析、父子分块、混合检索与 `knowledge_search` 工具 | 只依赖协议/核心、Jackson、PDFBox 与 POI，严禁依赖 Spring/AgentScope |
| [agentx-server](../agentx-server/) | 认证、REST、SSE、Worker、控制台 API 与配置装配 | 从认证主体解析作用域，提交 Run 只入队 |
| [agentx-persistence-jdbc](../agentx-persistence-jdbc/) | JDBC 存储、V1–V24 迁移、租约、事件、SQL Pre-Filter 索引与可选 `pgvector`/`tsvector` 实现 | 状态迁移和对应事件同事务提交，执行写入校验 Worker 与有效租约；`pgvector` 异常 fail-fast |
| [agentx-runtime-agentscope](../agentx-runtime-agentscope/) | 每轮新建 ReActAgent，支持 `dashscope`/`openai-compatible` 多模型路由 | 不跨 Run 复用会话状态，不公开模型内部消息 |
| [agentx-connector-http](../agentx-connector-http/) / [agentx-connector-mcp](../agentx-connector-mcp/) | HTTP、OpenAPI、MCP 工具映射 | 保留显式白名单、身份委派、资源级授权和写审批 |
| [agentx-console](../agentx-console/) | 独立 Vue 3 + TypeScript + Vite 管理控制台（默认关闭） | 同源 Cookie/CSRF/RBAC，零 `v-html`/localStorage/admin key |
| [embed-sdk](../embed-sdk/) | JS 客户端、聊天组件、iframe、类型声明 | 宿主只使用短时、受限身份，长期管理员凭据留在服务端 |

一次请求从宿主身份换取短时令牌开始。创建会话后，服务端将 Run 入队。Worker 领取并续租，运行时按主体取得工具（含可选版本固定的 `knowledge_search`），写调用先申请审批。平台将增量、工具生命周期、检索引用和终态写入事件日志，客户端通过 SSE 订阅或按序号回放。设计依据见[架构起点](../architecture/0001-foundation.md)、[异步运行](../architecture/0003-async-runs-and-event-streams.md)、[租约恢复](../architecture/0004-run-leases-and-recovery.md)与[知识库和混合 RAG](../architecture/0304-knowledge-base-and-hybrid-rag.md)。

## 2. 能力与缺口

| 领域 | 当前可用（v0.303） | 后续可验证的能力 |
| --- | --- | --- |
| 运行与会话 | 异步执行、流式输出、取消、幂等启动、Agent 发布版本固定、归档/恢复；可选 PG `LISTEN/NOTIFY` 唤醒（默认关闭、自动回退轮询），监听器使用独立非池化直连与 `UNLISTEN` 停机清理，双实例压测基线 | 跨区域部署与托管运维（后续） |
| 模型与上下文 | Echo、AgentScope、`dashscope`/`openai-compatible` 多模型路由、有界会话历史 | 按租户密钥隔离与在线评测（后续） |
| 知识库与 RAG | 六类格式解析、父子分块、租约式异步摄取、SQL Pre-Filter 混合检索、引用展示、控制台元数据在线编辑 UI；V24 `search_tokens` 与可选 `pgvector`/`tsvector`（默认 `jdbc` 不变），11.2k 子块尾部目标 100% 召回 | 远程 OCR/文档解析器 SPI 留待后续按需启动 |
| 工具与凭据 | HTTP 读写、OpenAPI 导入、MCP 白名单与刷新、OAuth 与凭据委派 | 外部系统（`wl95`）按资源授权、真实 OAuth 与 MCP 对端验证 |
| 权限与认证 | 多租户作用域、角色目录、V17 策略版本、V16 持久会话/多账号 RBAC/管理审计；标准 OIDC/SSO（PKCE+JWKS，默认关闭）使用 V23 跨实例共享事务表、Login-CSRF 浏览器绑定 Cookie、多受众 `azp` 校验与连接/请求超时分别接线；V21 跨实例登录失败限流 | 外部 IdP 生产联调（按需） |
| 审批与执行 | 四眼、多人票数、批量决定、V14 执行台账与人工核销、V15 Durable 恢复与 TTL 过期 | 真实业务端去重演练（`wl95`） |
| 运营与交付 | 健康、指标、Prometheus、告警、SIEM、成本汇总、统一验收脚本；多阶段非 root 镜像、双实例 Compose + Caddy 反代与无粘滞跨实例 OIDC 验收、V22 投递健康、只读运维概览页、V1–V24 29 张核心表备份恢复 | 生产监控告警平台对接与多区域部署（后续） |
| 嵌入体验 | SDK、组件、iframe、严格 iframe `sandbox`/CSP 零违规、Edge/Chrome/Firefox 三引擎矩阵（Firefox 通过 Docker 化无头 Firefox + Marionette 实跑 `passed`）、键盘/ARIA 回归与纯文本引用渲染 | Safari 矩阵（后续） |

### 当前证据

| 验证 | 结果 | 适用范围 |
| --- | --- | --- |
| `f84e9ac` Full 验收（`20261230-012502-4504b149`） | **PASSED（14/14，exit 0，workspaceDirty=false）** | 当前基线最终归档；Maven/控制台/embed-sdk/Node 宿主全绿，PostgreSQL 16 实库、**29** 张 `agentx_*` 表备份恢复（schema V24）、MCP SDK、管理观测、严格 CSP 三引擎矩阵 `edge=passed chrome=passed firefox=passed` 与控制台 E2E 全通过 |
| v0.303 专项 Compose 验收（`20261230-013248-9b4184a7`） | **PASSED（30/30）** | 无粘滞跨双实例 OIDC（A 发起、B 回调建会话）、绑定 Cookie 属性/清除、V23 状态仅哈希且已消费，叠加既有非 root/镜像内容/跨实例会话/共享 429/注销 401 |
| v0.303 pgvector 基准（`20261230T013534Z-fde20322`） | **PASSED** | 11,212 子块、12 个植入目标中选中 7 个 `chunk_id` 排名 >5000 的尾部目标：尾部召回 **100%**、候选覆盖 **100%**、`errorRate=0 (0/206)`、`duplicateExecutions=0`、`unauthorizedHits=0`；检索 p50/p95/p99 **842.82/3051.76/3063.15 ms**、JVM 堆峰值 **435.8 MB**；`jdbc` 基线容量覆盖 44.6% |
| v0.303 专项测试 | **PASSED** | `PgVectorKnowledgeSearchIndexTest` **8/8** + `PgVectorSchemaInitializerFailFastTest` **2/2** 于合并树真实 `pgvector/pgvector:pg16`/`postgres:16-alpine` 运行；`SchemaMigrationTest` **26/26**；`verify-docker-compose.ps1` 30 项；`verify-all.tests.ps1` 5 项 |
| `abda5f1` Full 验收（`20261229-111540-27149489`） | **PASSED（14/14，exit 0，workspaceDirty=false）** | 当前基线最终归档；28 张 `agentx_*` 表备份恢复（schema V22）、strict-csp 矩阵 Edge/Chrome `passed` + Firefox `blocked` |
| `0a80119` Full 验收（`20261229-110830-301adac1`） | **PASSED（14/14，exit 0，workspaceDirty=false）** | Maven **500**（PG 实库全量 **500/500**，默认本地 11 个 PG 门控跳过）、控制台 Vitest **47/47**、`embed-sdk` **41/41**、28 张 `agentx_*` 表备份恢复（schema V22）、Docker Compose **19/19**、严格 CSP 矩阵 Edge/Chrome `passed` + Firefox `blocked`、PG `LISTEN/NOTIFY` 实库测试通过、10k 分块基准门禁 0/0/0 |
| `35a7ac1` Full 验收（`20261229-071807-9d067543`） | **PASSED（13/13，exit 0）** | PostgreSQL 16 实库 **464/464**、控制台 Vitest **35/35**、`embed-sdk` **25/25**、MCP/可观测性/浏览器矩阵与真实浏览器 E2E |
| `fe80f9e` Local 验收（`20261229-093417-0ebbd204`） | **PASSED（8/8，exit 0）** | `0.301.0-SNAPSHOT` 9 模块编译单测、控制台 Vitest **36/36**、`embed-sdk` 与 `node-host`（P1/P2 收口后） |
| Docker 与跨引擎 | Docker Desktop 可运行；无本机 Firefox 时 `-UseDockerFirefox` 可取得真实 `passed`，未启用且未安装时仍显式 `blocked` | v0.303 矩阵 `edge=passed chrome=passed firefox=passed`（baseline + strict-csp，`cspViolations=0`、`a11ySemantics=true`），摘要 `target/browser-acceptance-matrix-summary.json` |
| 外部依赖 | 真实业务系统、外部 MCP 与真实 OAuth 提供商尚待验收 | 需要测试端点、最小权限账号和可核对的测试资源 |

## 3. 优先级依据

1. **纯 JDBC 候选池召回截断已由 V24 `pgvector`/`tsvector` 关闭。** v0.302 基准实测 `maxCandidates=5000` 在 11,200 子块仅覆盖 44.6% 且按 `chunk_id` 哈希任意截断；v0.303 以可选 `pgvector`/`tsvector`（默认 `jdbc` 不变）在严格 SQL Pre-Filter 下实测尾部目标 100% 召回，异常启动 fail-fast。
2. **多实例无状态部署缺口已由 M0 关闭。** V23 共享一次性 OIDC 事务表、浏览器绑定 Cookie 防 Login-CSRF、多 `aud` 的 `azp` 校验、`connectTimeoutMs` 接线与 `PgRunEventListener` 独立非池化连接/`UNLISTEN` 均已落地并经 Compose/实库验证。
3. **跨引擎验收已消除 Firefox `blocked`。** 无本机 Firefox 环境通过 `-UseDockerFirefox` 取得真实 `passed` 证据；显式 `blocked` 语义保留。
4. **`AGENTS.md` 已精简并保持可维护。** 从 19,309 字节降至 **15,246** 字节，历史细则与 v0.303 详版无损归档至 `architecture/CONSTRAINTS_ARCHIVE.md`。
5. **外部试点保持按需独立排期。** `wl95` 测试环境与真实凭据未就绪前继续暂挂；本轮未将 Echo、回环 IdP/合成数据表述为真实外部系统验收。

## 4. 七阶段路线图

阶段编号沿用原规划，表格按实际推进顺序排列。里程碑编号与 Maven 版本分开管理。

| 阶段 | 状态与估算 | 核心交付 | 退出条件 |
| --- | --- | --- | --- |
| **一 · 工程整理与自动化验收** | **已完成（v0.299）** | 单一入口、分层测试、构建标识、发布与文档规则 | 同一提交可复验，失败/跳过/阻塞可区分 |
| **三 · Agent 管理与控制台 MVP** | **已完成（v0.299）** | 管理员访问、Agent 配置发布、工作台、工具目录、调试与审批入口 | 双配置 Agent 发布与固定版本执行可追踪 |
| **四 · 企业权限与写操作治理** | **核心已完成（v0.300）** | 多角色 RBAC、V16 持久会话审计、V17 策略版本、V14 执行台账与核销、V15 Durable 恢复 | 通过重启、并发领取、超时丢回执演练，结果未知不盲重试 |
| **五 · 知识库与上下文** | **核心已完成（v0.301）** | 文档解析、父子分块、SQL Pre-Filter 混合检索、引用、`knowledge_search`、Agent 绑定 | 查询可追溯来源，未授权内容不进入检索或模型上下文 |
| **二 · 真实业务试点（`wl95`）** | 暂挂（待外部环境，5～8 人日） | 候选宿主 `wl95`、用户委派、两个只读工具、一个审批写工具 | 跨租户与资源越权被拒，实测写入与上游记录一致 |
| **六 · 生产交付与企业级加固** | **已完成（v0.302）** | 容器化双实例、V21 限流、OIDC/SSO、V22 投递状态/运维概览、压测、`LISTEN/NOTIFY`、严格 CSP/Firefox 矩阵 | 可重复部署与全表恢复，压测基线与跨引擎验收留档 |
| **七 · 大规模混合检索与多实例无状态闭环** | **已完成（v0.303，选项 A）** | V23 共享 OIDC 事务与安全修复、PG `LISTEN` 治理、`AGENTS.md` 瘦身、V24 `pgvector`/`tsvector` 索引与对比压测、Docker Firefox `passed` 实证 | Full 14/14 通过、无粘滞双实例 OIDC 30/30 通过、尾部目标 100% 召回且零泄露、矩阵 `edge=passed chrome=passed firefox=passed` |

### 后续延展边界

- **远程文档解析器 SPI**（原 M2 候选，留待后续按需启动）：可插拔挂接 WeKnora `docreader` / Docling / OCR / VLM 图片理解。
- **业务试点**（`wl95` 就绪后随时独立启动）：宿主后端签发短时身份，前端复用 `<agentx-chat>`，保留脱敏 Run、审批与业务核对证据。
- **暂不纳入**：多 Agent 编排、可视化工作流、跨会话长期记忆、代码沙箱、语音、完整计费/账单结算与连接器市场。
