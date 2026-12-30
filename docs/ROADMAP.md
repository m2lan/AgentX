# AgentX Platform 项目评估与开发路线图

评估日期 2026-12-28（更新 2026-12-30）· 阶段一、阶段三 MVP、阶段四核心（v0.300）、阶段五（v0.301）与阶段六（v0.302）已完成

**基线版本：`0.302.0-SNAPSHOT`（schema V22，`abda5f1`）。** 历史归档：[v0.299](iterations/v0.299-engineering-and-console.md) · [v0.300](iterations/v0.300-phase4-governance.md) · [v0.301](iterations/v0.301-knowledge-rag.md) · [v0.302](iterations/v0.302-production-delivery.md)。阶段六 · 生产交付与企业级加固已交付；因 `wl95` 测试环境尚未就绪，阶段二继续暂挂。**当前下一轮为阶段七 · 大规模混合检索与多实例无状态闭环（v0.303，选项 A，9～11 人日）**：涵盖共享 OIDC 事务表（V23）与 v0.302 遗留加固、PostgreSQL 原生 `pgvector` + `tsvector` 混合检索（V24）解决 11.2k 子块 44.6% 截断瓶颈、Firefox 实机/容器化补跑与全量门禁，任务清单见 [下一轮开发计划](NEXT_ITERATION.md)。

## 1. 项目定位与架构

AgentX Platform 是可独立部署的通用 Agent 服务。宿主通过 HTTP、SSE、JS SDK、Web Component 或 iframe 接入，自托管和托管部署共用内核。`wl95` 和 `wl95-admin-ui` 可作为未来的首个业务试点。平台与工作区的 `agent-standalone`、Spring AI、RuoYi 保持独立，不复制宿主的类、表或装配逻辑。

当前技术基线为 Java 17、Spring Boot 4.1.0、AgentScope 2.0.5。本地默认 Echo 和 SQLite，真实模型按配置启用，生产数据库目标为 PostgreSQL。

| 模块 | 已有职责 | 后续开发应保持的边界 |
| --- | --- | --- |
| [agentx-protocol](../agentx-protocol/) | 对外请求、响应、事件与引文 DTO | 保持 `/v1` 兼容，公共类型不含框架对象 |
| [agentx-core](../agentx-core/) | 会话、Run、工具、审批、配额、审计、知识库等领域服务和端口 | 业务规则集中在核心，不依赖 Spring、HTTP 或模型 SDK |
| [agentx-knowledge](../agentx-knowledge/) | 纯 Java 文档解析、父子分块、混合检索与 `knowledge_search` 工具 | 只依赖协议/核心、Jackson、PDFBox 与 POI，严禁依赖 Spring/AgentScope |
| [agentx-server](../agentx-server/) | 认证、REST、SSE、Worker、控制台 API 与配置装配 | 从认证主体解析作用域，提交 Run 只入队 |
| [agentx-persistence-jdbc](../agentx-persistence-jdbc/) | JDBC 存储、V1–V22 迁移、租约、事件与 SQL Pre-Filter 索引 | 状态迁移和对应事件同事务提交，执行写入校验 Worker 与有效租约 |
| [agentx-runtime-agentscope](../agentx-runtime-agentscope/) | 每轮新建 ReActAgent，支持 `dashscope`/`openai-compatible` 多模型路由 | 不跨 Run 复用会话状态，不公开模型内部消息 |
| [agentx-connector-http](../agentx-connector-http/) / [agentx-connector-mcp](../agentx-connector-mcp/) | HTTP、OpenAPI、MCP 工具映射 | 保留显式白名单、身份委派、资源级授权和写审批 |
| [agentx-console](../agentx-console/) | 独立 Vue 3 + TypeScript + Vite 管理控制台（默认关闭） | 同源 Cookie/CSRF/RBAC，零 `v-html`/localStorage/admin key |
| [embed-sdk](../embed-sdk/) | JS 客户端、聊天组件、iframe、类型声明 | 宿主只使用短时、受限身份，长期管理员凭据留在服务端 |

一次请求从宿主身份换取短时令牌开始。创建会话后，服务端将 Run 入队。Worker 领取并续租，运行时按主体取得工具（含可选版本固定的 `knowledge_search`），写调用先申请审批。平台将增量、工具生命周期、检索引用和终态写入事件日志，客户端通过 SSE 订阅或按序号回放。设计依据见[架构起点](../architecture/0001-foundation.md)、[异步运行](../architecture/0003-async-runs-and-event-streams.md)、[租约恢复](../architecture/0004-run-leases-and-recovery.md)与[知识库和混合 RAG](../architecture/0304-knowledge-base-and-hybrid-rag.md)。

## 2. 能力与缺口

| 领域 | 当前可用（v0.302） | 后续可验证的能力 |
| --- | --- | --- |
| 运行与会话 | 异步执行、流式输出、取消、幂等启动、Agent 发布版本固定、归档/恢复；可选 PG `LISTEN/NOTIFY` 唤醒（默认关闭、自动回退轮询）与双实例压测基线 | `PgRunEventListener` 独立非池化连接治理与 `UNLISTEN`（v0.303 M0） |
| 模型与上下文 | Echo、AgentScope、`dashscope`/`openai-compatible` 多模型路由、有界会话历史 | 按租户密钥隔离与在线评测（后续） |
| 知识库与 RAG | 六类格式解析、父子分块、租约式异步摄取、SQL Pre-Filter 混合检索、引用展示、控制台元数据在线编辑 UI、11.2k 子块压测基线 | 已实测 `maxCandidates=5000` 在 11.2k 子块仅覆盖 44.6% 且按哈希截断；**v0.303 M1 落地 `pgvector`/`tsvector`（V24）**，远程 OCR 解析器 SPI 留待后续 |
| 工具与凭据 | HTTP 读写、OpenAPI 导入、MCP 白名单与刷新、OAuth 与凭据委派 | 外部系统（`wl95`）按资源授权、真实 OAuth 与 MCP 对端验证 |
| 权限与认证 | 多租户作用域、角色目录、V17 策略版本、V16 持久会话/多账号 RBAC/管理审计；标准 OIDC/SSO（PKCE+JWKS，默认关闭）、V21 跨实例登录失败限流 | **v0.303 M0 落地 V23 共享 OIDC 事务表**、浏览器绑定 Cookie、`azp` 与 `connectTimeoutMs` 修复 |
| 审批与执行 | 四眼、多人票数、批量决定、V14 执行台账与人工核销、V15 Durable 恢复与 TTL 过期 | 真实业务端去重演练（`wl95`） |
| 运营与交付 | 健康、指标、Prometheus、告警、SIEM、成本汇总、统一验收脚本；多阶段非 root 镜像、双实例 Compose + Caddy 反代、V22 投递健康、只读运维概览页、全表备份恢复 | 无粘滞双实例 OIDC Compose 验收（v0.303）；生产监控告警平台对接与多区域部署（后续） |
| 嵌入体验 | SDK、组件、iframe、严格 iframe `sandbox`/CSP 零违规、Edge/Chrome 矩阵、Firefox 显式状态、键盘/ARIA 回归与纯文本引用渲染 | **v0.303 M3 补齐 Firefox 实机/容器化 `passed` 证据**；Safari 矩阵（后续） |

### 当前证据

| 验证 | 结果 | 适用范围 |
| --- | --- | --- |
| `abda5f1` Full 验收（`20261229-111540-27149489`） | **PASSED（14/14，exit 0，workspaceDirty=false）** | 当前基线最终归档；28 张 `agentx_*` 表备份恢复（schema V22）、strict-csp 矩阵 Edge/Chrome `passed` + Firefox `blocked` |
| `0a80119` Full 验收（`20261229-110830-301adac1`） | **PASSED（14/14，exit 0，workspaceDirty=false）** | Maven **500**（PG 实库全量 **500/500**，默认本地 11 个 PG 门控跳过）、控制台 Vitest **47/47**、`embed-sdk` **41/41**、28 张 `agentx_*` 表备份恢复（schema V22）、Docker Compose **19/19**、严格 CSP 矩阵 Edge/Chrome `passed` + Firefox `blocked`、PG `LISTEN/NOTIFY` 实库测试通过、10k 分块基准门禁 0/0/0 |
| `35a7ac1` Full 验收（`20261229-071807-9d067543`） | **PASSED（13/13，exit 0）** | PostgreSQL 16 实库 **464/464**、控制台 Vitest **35/35**、`embed-sdk` **25/25**、MCP/可观测性/浏览器矩阵与真实浏览器 E2E |
| `fe80f9e` Local 验收（`20261229-093417-0ebbd204`） | **PASSED（8/8，exit 0）** | `0.301.0-SNAPSHOT` 9 模块编译单测、控制台 Vitest **36/36**、`embed-sdk` 与 `node-host`（P1/P2 收口后） |
| Docker 与跨引擎 | Docker Desktop 已可运行；Firefox 未安装时矩阵显式标记 `blocked` | 本机 Edge/Chrome 严格 CSP 与 Firefox `blocked` 状态已留档；v0.303 计划补齐 Docker 化 Firefox `passed` |
| 外部依赖 | 真实业务系统、外部 MCP 与真实 OAuth 提供商尚待验收 | 需要测试端点、最小权限账号和可核对的测试资源 |

## 3. 优先级依据

1. **压测已证实纯 JDBC 候选池在大规模知识库存在召回截断。** v0.302 基准实测 `maxCandidates=5000` 在 11,200 子块仅覆盖 44.6% 且按 `chunk_id` 哈希任意截断，v0.303 M1 必须引入可选 `pgvector` + `tsvector`（V24）并在严格 SQL Pre-Filter 下实现 100% 召回覆盖。
2. **多实例无状态部署仍差共享 OIDC 事务表与连接治理。** v0.302 审查发现 OIDC `pending` 为单实例内存、未绑定浏览器 Cookie 防 Login-CSRF、多 `aud` 未校验 `azp`、`connectTimeoutMs` 未接线，以及 `PgRunEventListener` 长期占用 HikariCP 连接池；均纳入 v0.303 M0 收口。
3. **跨引擎验收需消除 Firefox `blocked`。** 本机无 Firefox 导致矩阵停留在 `blocked`，v0.303 M3 提供可选 Docker 无头 Firefox 验收路径拿到真实 `passed` 证据。
4. **`AGENTS.md` 规则文件需保持精简可读。** 当前 19,309 字节逼近 20 KB 上限，v0.303 M0 无损归档早期细则腾出维护余量。
5. **外部试点保持按需独立排期。** `wl95` 测试环境与真实凭据未就绪前继续暂挂，不阻塞主线可本地离线/Docker 复验的架构演进。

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
| **七 · 大规模混合检索与多实例无状态闭环** | **当前下一轮（v0.303，选项 A，9～11 人日）** | V23 共享 OIDC 事务与安全修复、PG `LISTEN` 治理、`AGENTS.md` 瘦身、V24 `pgvector`/`tsvector` 索引与对比压测、Firefox `passed` 实证 | 无粘滞双实例 OIDC 通过、尾部目标 100% 召回且零泄露、矩阵无 `blocked` |

### 后续延展边界

- **远程文档解析器 SPI**（原 M2 候选，留待后续按需启动）：可插拔挂接 WeKnora `docreader` / Docling / OCR / VLM 图片理解。
- **业务试点**（`wl95` 就绪后随时独立启动）：宿主后端签发短时身份，前端复用 `<agentx-chat>`，保留脱敏 Run、审批与业务核对证据。
- **暂不纳入**：多 Agent 编排、可视化工作流、跨会话长期记忆、代码沙箱、语音、完整计费/账单结算与连接器市场。
