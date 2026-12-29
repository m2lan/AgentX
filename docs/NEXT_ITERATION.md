# 下一轮开发任务清单｜通用模型接口、Durable 补齐与知识库检索 RAG（v0.301）

2026-12-29 · 状态：**已完成（M0～M4 已实现并通过本地 Full 验收）** · 基线：`v0.300 + P2 加固`（`9b4d8a0`） · [返回路线图](ROADMAP.md) · [上轮归档（v0.300）](iterations/v0.300-phase4-governance.md) · [本轮进度](iterations/v0.301-progress.md)

> 本文档为正式可指派的下一轮任务清单，**不包含已实现代码**。因 `wl95` 测试环境尚未就绪，本轮先跳过阶段二（`AX-004`/`AX-009`），主线推进 **M0（OpenAI 兼容模型/Embedding/Rerank + Durable 审批 TTL 过期调度）+ 阶段五（权限隔离的知识库与混合检索 RAG）**。执行人请按依赖、模块边界与验收标准逐项交付，每完成一项勾选并附测试/报告引用。

## 1. 目标与借鉴 Tencent/WeKnora 的工程取舍

本轮要交付两项可在本地完整离线验收、且直接面向生产的能力：

1. **通用模型与 Durable 审批补齐（M0）**：补齐 `openai-compatible` 适配器及 `EmbeddingClient`/`Reranker` 端口（摆脱单一 `dashscope` 限制），并补齐 v0.300 `durable-resume` 原型的后台审批 TTL 过期调度与孤立 checkpoint 清理。
2. **权限隔离的知识库与混合检索 RAG（阶段五，M1～M4）**：让管理员可在控制台上传企业文档、治理结构化分块并测试检索命中；让 Agent 版本固定绑定知识库，通过受控内置只读工具 `knowledge_search`（**Agentic RAG**）输出带定位符与安全摘录的可核查引用，并确保未授权内容在检索前即被拦截。

### 借鉴 Tencent/WeKnora 的取舍清单

| WeKnora 实践 | 在 AgentX 中的落地方案 | 原因 |
| --- | --- | --- |
| 文档解析与核心解耦（`docreader`） | 新增 `agentx-knowledge` 模块与 `DocumentParser` 端口；内置纯 Java 解析器（`.md`/`.txt`/`.json`/`.csv`/`.pdf`/`.docx`），预留远程 HTTP/gRPC 解析器扩展点（未来可挂接 WeKnora `docreader` / Docling / MinerU） | 保持单 JAR 交付，不强制引入 Python 微服务 |
| 父子结构化分块（Parent-Child + Heading） | 按标题树切分，保存 `parent_chunk_id`、`heading_path`、`locator`（页码/行号/Sheet）；细粒度子块检索，父块/邻接窗回填上下文 | 避免固定长度切块丢失章节标题与表格语义 |
| 分块可视化治理 | 控制台暴露分块列表、定位符、父子关系、单块启停、文本微调与单块重算索引 | 管理员可直接定位并修复“漏召回/错召回” |
| 混合检索 + RRF + Rerank | BM25 稀疏检索 + 稠密向量检索双路召回 → RRF 融合 → 可选 `Reranker` 重排 → 分数阈值与预算裁剪 | 兼顾专有名词精确匹配与语义泛化 |
| 可核查引用 | 输出结构化安全引用（文档标题、章节、定位符、得分、有界纯文本摘录），通过 `retrieval.completed` 事件与 `RunView.citations` 返回 | 回答可追溯来源，防止模型伪造引用 |
| 异步入库任务（对应 Asynq） | 不引入 Redis/Asynq，复用 AgentX **数据库条件 `UPDATE` + 租约 Worker** 模式 | 零新增基础设施依赖，支持多实例抢占与重启续跑 |
| 多租户强权限隔离 | **强化为检索前 Pre-Filter**：在召回与打分前强制过滤 `tenant_id`、`workspace_id`、`allowed_roles`、`enabled`、`READY` 文档及 Agent 绑定 `kb_ids` | 未授权内容绝不进入候选集、Rerank 或模型上下文 |

**刻意不引入**：GraphRAG/Neo4j、强制 Qdrant/Milvus/Elasticsearch/Redis 部署、飞书/Confluence/Notion/GitLab 自动同步、VLM 图片理解、自维护 Wiki、IM 机器人渠道。

## 2. 里程碑与工期总表

| 里程碑 | 任务编号 | 优先级 | 预计人日 | 演示与交付结果 |
| --- | --- | --- | ---: | --- |
| **M0 · 通用模型与 Durable 审批补齐** | AX-020、AX-021 | P0 | 3 | 支持 `openai-compatible` 模型/Embedding/Rerank；durable 审批 TTL 到期自动推进与孤立 checkpoint 清理 |
| **M1 · 知识库模型、解析分块与异步入库** | AX-022、AX-023 | P0 | 4～5 | 知识库/文档/父子分块持久化与租约 Worker 异步入库、失败重试与重建索引（schema **V18**） |
| **M2 · 混合检索、Pre-Filter 与 Agentic RAG** | AX-024、AX-025 | P0 | 4～5 | BM25 + 向量 + RRF + Rerank；强 Pre-Filter 隔离；Agent 版本固定绑定知识库与 `knowledge_search` 工具（schema **V19–V20**） |
| **M3 · 控制台知识库、分块治理与引用展示** | AX-026、AX-027 | P0 | 3～4 | 知识库/文档/分块启停编辑页、检索测试台、Agent 绑定、调试页与 `<agentx-chat>` 纯文本引用展示 |
| **M4 · 离线可重复 RAG 验收与安全矩阵** | AX-028 | P0 | 2 | 纳入 `verify-all.ps1`（Local/Full）：V17→V20 升级、零泄露安全矩阵与真实浏览器端到端验收 |

总计 **16～19 人日**（全部可在本地离线完成，不依赖外部 `wl95` 环境）。

**执行约束**：

- 严格遵守 [AGENTS.md](../AGENTS.md) 中的模块依赖方向与安全不变量。
- 数据库变更只追加向前迁移（**V18 → V19 → V20**），并在 `JdbcSchemaMigrator` 登记，绝不修改已发布迁移。
- 关键设计取舍记录新 ADR（从 **`architecture/0304-*.md`** 起编号，例如 `0304-knowledge-base-and-hybrid-rag.md`）。

---

## 3. M0 · 通用模型接口与 Durable 审批补齐（P0，3 人日）

### AX-020 · OpenAI 兼容 Model / Embedding / Rerank 适配器（2 人日）

- **前置依赖**：无（基于 v0.300 `ModelRegistry`）。
- **涉及模块**：
  - `agentx-core`：新增端口 `EmbeddingClient`（批量文本转向量、模型标识与维度信息）与 `Reranker`（query + 候选文本列表返回归一化分数，可选启用），提供离线确定性 `ContractEmbeddingClient` 供本地单测/E2E。
  - `agentx-runtime-agentscope` / `agentx-server`：在模型注册表中新增 `provider=openai-compatible`（通过 `base-url` + `api-key-env` + `model` 接入 OpenAI / vLLM / Ollama / 兼容网关）；支持配置 `agentx.knowledge.embedding.*` 与可选 `agentx.knowledge.rerank.*`（支持 `contract` / `dashscope` / `openai-compatible`）。
- **契约与不可违背边界**：
  - 缺 API Key、空 `base-url`、未知 provider、维度不一致均在启动时 fail-fast。
  - 所有端点、base URL、API Key 仅存于服务端，绝不下发浏览器或写入 Agent 版本/知识库表。
  - `model.usage` 与 `model.cost` 继续记录实际命中模型名；Embedding/Rerank 响应体有界读取且禁止跟随重定向，失败不泄露上游错误正文。
- **必补测试与退出证据**：
  - [x] `OpenAiCompatibleModelTest` / `EmbeddingClientTest`（本地回环 HTTP 桩）：验证鉴权头、请求/响应映射、维度校验、非 2xx 安全错误与无重定向。
  - [x] `AgentScopeRuntimeConfigurationTest`：校验 `openai-compatible` 与 `dashscope` 可同时注册于 `ModelRegistry` 且缺参数启动失败。
  - [x] `ContractEmbeddingClient` 确定性测试：相同文本输出稳定归一化向量，相似词项具有可区分余弦相似度。

### AX-021 · Durable 审批 TTL 过期调度与孤立 checkpoint 清理（1 人日）

- **前置依赖**：无（基于 v0.300 `V15` checkpoint）。
- **涉及模块**：
  - `agentx-core`：`ToolApprovalStore` / `ApprovalCheckpointStore` 补充批量扫描超期 `PENDING` 审批（关联等待 checkpoint）与过期/遗留 checkpoint 清理方法。
  - `agentx-server`：新增 `ApprovalExpiryWorker`（默认间隔 `agentx.approval.expiry-check-interval-ms=5000`，仅在 `agentx.approval.durable-resume=true` 时激活），把超过 `agentx.approval.ttl-ms` 的 `PENDING` 审批原子转为 `EXPIRED` 并写 `approval.decided`，由既有 `ApprovalResumeService` 领取并安全失败对应 Run、完成 checkpoint。
- **契约与不可违背边界**：
  - `agentx.approval.durable-resume` **默认仍保持 `false`**；未显式开启时不激活新调度器。
  - 过期条件更新必须使用跨 SQLite/H2/PostgreSQL 的条件 `UPDATE`（仅 `status='PENDING'` 且 `created_at <= cutoff`），禁止 `SELECT ... FOR UPDATE`；过期决不调用写工具。
  - 若 Run 已进入终态但 checkpoint 仍为 `WAITING_APPROVAL`/`CLAIMED`，清理任务将其收敛至 `CANCELLED`/`COMPLETED`（记录日志计数，不改终态 Run）。
- **必补测试与退出证据**：
  - [x] `JdbcApprovalExpiryTest`（H2 + SQLite）与 `PostgresJdbcAcceptanceTest`：并发过期扫描仅产生一次 `approval.decided(expired)`；已决定审批不会被误标过期。
  - [x] `DurableApprovalRestartTest`：开启 `durable-resume=true` 且短 TTL 时，未批准的挂起 Run 在重启后被自动推进为 `FAILED`、写工具调用次数为 **0**、checkpoint 终结。

---

## 4. M1 · 知识库模型、解析分块与异步入库（阶段五前半，P0，4～5 人日）

### AX-022 · 知识库、文档与分块领域契约及 JDBC 存储（2 人日）

- **前置依赖**：无。
- **涉及模块与迁移**：
  - `agentx-protocol`：新增 `KnowledgeBaseView`、`KnowledgeDocumentView`、`KnowledgeChunkView`、`KnowledgeCitationView` 等只读 DTO。
  - `agentx-core`：新包 `core/knowledge/` 定义 `KnowledgeBase`、`KnowledgeDocument`、`KnowledgeChunk`、`KnowledgeBaseStatus`（`ACTIVE`/`ARCHIVED`）、`DocumentStatus`（`PENDING`/`PARSING`/`CHUNKING`/`INDEXING`/`READY`/`FAILED`）、`KnowledgeStore` 端口与 `KnowledgeService`。
  - `agentx-persistence-jdbc`：新增迁移 **`V18__knowledge_bases.sql`** 并在 `JdbcSchemaMigrator` 登记。
- **数据与权限契约**：
  - `agentx_knowledge_base`：复合主键 `(tenant_id, workspace_id, kb_id)`，含 `name`、`description`、`status`、`chunk_config_json`、`allowed_roles_json`、`embedding_model`、`revision`、审计时间/人。启用非空 `RoleCatalog` 时校验 `allowed_roles`。
  - `agentx_knowledge_document`：`document_id` 主键，关联 `(tenant_id, workspace_id, kb_id)`，含 `filename`、`mime_type`、`size_bytes`、`content_sha256`、`raw_content_blob`（或受控本地对象存储路径，需校验不越界）、`status`、`error_code`（固定安全码）、`lease_owner`、`lease_expires_at`、`attempt_count`。同知识库 `content_sha256` 幂等去重或返回 `409`。
  - `agentx_knowledge_chunk`：`chunk_id` 主键，含 `parent_chunk_id`（可空）、`chunk_index`、`heading_path`、`locator`（如 `page:3` / `line:12-40` / `sheet:Orders!1-20`）、`content`、`token_estimate`、`enabled`（布尔，默认 true）、`content_sha256`。
  - 全部列表接口使用稳定全序与 keyset 游标，禁止 offset；未知或越界资源统一返回 `404`；归档知识库阻止新文档上传与新 Agent 绑定（`409`），不物理删除历史数据。
- **必补测试与退出证据**：
  - [x] `KnowledgeServiceTest`：作用域隔离、`RoleCatalog` 校验、归档阻止新上传/绑定、keyset 分页、`content_sha256` 去重。
  - [x] `JdbcKnowledgeStoreTest`（SQLite 重启 + H2 并发修订/租约抢占）与 `SchemaMigrationTest`（全新库 + V17→V18 升级）。

### AX-023 · `agentx-knowledge` 解析器、父子分块与异步入库 Worker（2～3 人日）

- **前置依赖**：AX-020（`EmbeddingClient` 端口）、AX-022。
- **涉及模块**：
  - 新增 Maven 模块 **`agentx-knowledge`**（仅依赖 `agentx-core` 与 `agentx-protocol`，零 Spring/AgentScope 依赖），纳入根 `pom.xml`。
  - `agentx-server`：装配 `KnowledgeIngestionWorker`（复用 `RunWorker` 租约调度模式，默认关闭或随 `agentx.knowledge.enabled=true` 启用）。
- **核心设计**：
  - `DocumentParser` 端口：内置纯 Java 解析器支持 `.md`（保留标题层级树）、`.txt`、`.json`、`.csv`（保留表头）、`.pdf` 与 `.docx`（选用轻量且协议兼容的纯 Java 库并在 pom 中锁定版本）；预留远程解析器接口（后续可接入 WeKnora `docreader` / Docling / MinerU）。
  - 安全硬限制（可配，默认保守值）：单文件大小上限（如 10 MiB）、最大页数/行数、最大分块数（如 2,000）、`.docx` 解压比率上限（防 ZIP 炸弹）、MIME 与扩展名双重校验、拒绝执行宏/外部实体（XXE 防护）。
  - 父子结构分块器（`ParentChildChunker`）：按标题/段落切出父块（如 800～1,500 chars）与子块（如 200～450 chars，可配 overlap）；每个子块继承 `heading_path`、`locator` 与 `parent_chunk_id`。
  - `KnowledgeIngestionWorker`：条件 `UPDATE` 抢占 `PENDING`/租约过期文档 → `PARSING → CHUNKING → INDEXING → READY`（失败记录固定安全 `error_code` 为 `FAILED`，不写入异常栈/文档正文）；支持单文档重建索引与单块重算索引。
- **必补测试与退出证据**：
  - [x] 各格式解析与父子分块单测（含中文标题 Markdown、多表头 CSV、损坏/加密 PDF、超大文件与 XXE/ZIP 炸弹回归）。
  - [x] `KnowledgeIngestionWorkerTest`：异步入库成功、解析失败置 `FAILED` 且不泄露正文、双 Worker 并发抢占仅一个执行、模拟中断后租约过期可恢复。

---

## 5. M2 · 混合检索、Pre-Filter 隔离与 Agentic RAG（阶段五后半，P0，4～5 人日）

### AX-024 · 混合检索引擎与强制 Pre-Filter 隔离（2.5～3 人日）

- **前置依赖**：AX-020、AX-022、AX-023。
- **涉及模块与迁移**：
  - `agentx-persistence-jdbc`：新增迁移 **`V19__knowledge_search_index.sql`** 并在 `JdbcSchemaMigrator` 登记。
  - `agentx-core` / `agentx-knowledge` / `agentx-persistence-jdbc`：定义 `KnowledgeSearchIndex` 端口、中文/英文混合分词器（如 N-gram/双字切分 + 英文词项归一，零重型外部分词库依赖）、BM25 稀疏打分器、向量余弦相似度检索器、RRF（Reciprocal Rank Fusion，`k=60` 默认可配）融合器、可选 `Reranker` 调用及父块上下文回填与字符预算裁剪。
- **存储与检索契约**：
  - `agentx_knowledge_chunk_index`：存储子块归一化向量（或 JSON/BYTEA float32）、词项计数/长度元数据与冗余过滤列（`tenant_id`/`workspace_id`/`kb_id`/`document_id`/`enabled`）用于下推 Pre-Filter；PostgreSQL 保持纯 JDBC 兼容并预留可选 `pgvector` 适配器扩展点。
  - **强制安全不变量（Pre-Filter）**：`tenant_id`、`workspace_id`、Run 角色快照命中 `allowed_roles`（空表示不限制角色，非空须有交集）、`kb.status = ACTIVE`、`doc.status = READY`、`chunk.enabled = true` 以及 Agent 绑定的 `kb_ids` **全部在召回与打分前执行**；严禁先召回全库再在内存中过滤。
  - 父块回填：同一父块多个子块命中时自动去重并合并为父块上下文（受 `maxContextChars` 硬预算裁剪），避免重复消耗 token。
  - 返回 `KnowledgeSearchHit` 列表，包含 `kbId`、`documentId`、`documentName`、`chunkId`、`parentChunkId`、`headingPath`、`locator`、各项得分（`bm25Score`/`vectorScore`/`rrfScore`/`rerankScore`）与有界纯文本摘录。
- **必补测试与退出证据**：
  - [x] 检索准确性单测：纯关键词（编号/专有名词）靠 BM25 命中、语义改写靠向量命中、混合 query 经 RRF 提升 Top-1、可选 `Reranker` 改变最终排序、父块合并去重与字符预算生效。
  - [x] 零泄露隔离测试：跨租户、跨工作区、角色不匹配、未绑定知识库、已禁用分块、已归档知识库、非 `READY` 文档在 **SQLite、H2 与 PostgreSQL** 上均严格返回 0 条。

### AX-025 · Agent 版本绑定知识库与 Agentic RAG 引用事件（1.5～2 人日）

- **前置依赖**：AX-024。
- **涉及模块与迁移**：
  - `agentx-persistence-jdbc`：新增迁移 **`V20__agent_knowledge_bindings.sql`**（为 `agentx_agent_definition` 与 `agentx_agent_version` 追加 `knowledge_config_json`，默认值空绑定兼容旧数据）。
  - `agentx-core` / `agentx-protocol`：`AgentDraft`/`AgentVersion`/`AgentRunConfiguration` 追加不可变 `knowledgeBaseIds`（最多 16 个，字典序去重）及检索参数（`topK` 1–20、`minScore`、`maxContextChars`）。发布时校验所有 `kbId` 存在、同租户/工作区且为 `ACTIVE`（否则 400）。
  - `agentx-runtime-agentscope` / `agentx-server`：
    - 当 `AgentRunConfiguration.knowledgeBaseIds` 非空时，向该 Run 注入平台内置只读工具 **`knowledge_search`**（实现 `ReadOnlyTool`，严格走既有工具作用域/角色快照/审计事件/取消中断链路，不接受模型传入 `tenantId`/`workspaceId`/`kbIds` 越界覆盖）。
    - 每次 `knowledge_search` 完成发射脱敏事件 **`retrieval.completed`**（只含 `toolCallId`、`kbId`、`documentId`、`documentName`、`chunkId`、`headingPath`、`locator`、`score`、`excerpt`（≤300 字符纯文本），不含向量或未命中/未授权内容）。
    - `RunView` 追加可选只读字段 `citations`（向后兼容旧客户端，未绑定或未命中时为空数组）。
- **不可违背边界**：
  - 模型参数不能扩大 `knowledgeBaseIds` 或绕过知识库 `allowed_roles`。
  - 未绑定知识库的 Agent 与旧未托管 Run **不注册** `knowledge_search` 工具，行为零变化。
  - 检索摘录与引用为纯文本元数据，绝不把文档正文写入服务器日志或管理员审计表。
- **必补测试与退出证据**：
  - [x] `RunServiceAgentVersionTest` 扩展：发布 v1（绑定 KB-A）提交 Run，再发布 v2（绑定 KB-B）并恢复 Worker，旧 Run 只检索 KB-A、新 Run 只检索 KB-B；未绑定 Agent 不出现 `knowledge_search`。
  - [x] 运行时测试：模型企图在工具参数中塞入 `kbId=KB-OTHER` 或 `tenantId=foreign` 时被忽略/拒绝，零越权召回；`retrieval.completed` 与 `RunView.citations` 字段脱敏且有序。

---

## 6. M3 · 控制台知识库、分块治理与引用展示（P0，3～4 人日）

### AX-026 · 控制台知识库、文档与分块治理页（2 人日）

- **前置依赖**：AX-022、AX-023。
- **涉及模块**：
  - `agentx-server`：新增 `/console/api/knowledge-bases/**`（复用现有 `HttpOnly + SameSite=Strict` Cookie、CSRF、同源 Origin、`ConsoleSessionStore` 与 V16 `AdminAuditService`）：列表/创建/更新/归档/恢复知识库、文档上传（multipart 有界大小校验）/列表/重试/重建索引、分块分页列表/启停/编辑单块并触发单块重算索引。
  - `agentx-console`：侧边栏新增“知识库”入口（按 RBAC 控制写操作按钮：仅 `platform_admin`/`workspace_admin` 可写，`auditor` 只读），新增 `KnowledgeBasesView.vue` 与 `KnowledgeBaseDetailView.vue`（文档列表 / 分块检视 / 检索测试标签页）。
- **不可违背边界**：
  - 管理操作审计仅记录动作（`kb.create`/`kb.update`/`kb.archive`/`kb.restore`/`kb.doc_upload`/`kb.doc_reindex`/`kb.chunk_update`）与 ID/结果，**不记录上传文档内容或分块正文**。
  - 前端所有分块内容、文档标题与错误提示一律文本插值，禁止 `v-html`。
- **必补测试与退出证据**：
  - [x] `ConsoleKnowledgeApiTest`：401/403/404/409、CSRF/跨站、RBAC（`auditor` 只读）、上传超限拒绝、审计脱敏断言。
  - [x] `KnowledgeBasesView.test.ts` & `KnowledgeBaseDetailView.test.ts`：空状态、上传状态轮询、分块启停与编辑提交、401 统一跳回 `/login`。

### AX-027 · 检索测试台、Agent 知识库绑定与引用展示（1～2 人日）

- **前置依赖**：AX-024、AX-025、AX-026。
- **涉及模块**：
  - `agentx-console`：
    - `KnowledgeBaseDetailView.vue` 新增“检索测试”页签（纯只读 `POST /console/api/knowledge-bases/{kbId}/search-test`，展示 BM25/向量/RRF/Rerank 得分与命中分块，不写入 Run 历史）。
    - `AgentDetailView.vue` 新增知识库多选绑定与检索参数（`topK`/`minScore`/`maxContextChars`），草稿/已发布差异与版本历史同步展示 `knowledgeBaseIds`。
    - `DebugPanel.vue` 展示 `retrieval.completed` 事件与最终纯文本来源引用卡片（文档名、章节路径、定位符、摘录）。
  - `embed-sdk`：`<agentx-chat>` 与 `.d.mts` 类型声明支持可选渲染 `citations` / `retrieval.completed` 纯文本来源列表（继续只用 `textContent`）。
- **必补测试与退出证据**：
  - [x] `AgentDetailView.test.ts` / `DebugPanel.test.ts`：知识库绑定保存/发布、引用卡片纯文本渲染（含 XSS 载荷测试确保不执行脚本）。
  - [x] `embed-sdk` Node 测试：`citations` 类型与 `<agentx-chat>` 安全渲染断言通过，tsc 零错误。

---

## 7. M4 · 离线可重复 RAG 验收与安全矩阵（P0，2 人日）

### AX-028 · 统一验收集成与真实浏览器 E2E（2 人日）

- **前置依赖**：M0～M3 全部合入。
- **涉及模块**：
  - `agentx-console/acceptance/console-e2e.mjs` & `scripts/verify-console-acceptance.ps1`：扩展端到端路径（使用 `ContractEmbeddingClient` + `agentx.runtime=contract` + 本地合成 Markdown/CSV 文档）。
  - `scripts/verify-all.ps1`：确保 `agentx-knowledge` 单测纳入 `Local`，PostgreSQL 16 实库 `V17→V20` 与 RAG 零泄露矩阵纳入 `Full`。
  - `architecture/0035-acceptance-runbook.md`：补充在线真实模型 + 真实 Embedding/Rerank 验收步骤（与离线 `contract` 验收严格区分）。
- **退出证据**：
  - [x] `verify-all.ps1 -Profile Full` 全绿通过（exit 0），报告落盘 `target/verification/<run>/summary.md`。
  - [x] 真实浏览器 E2E 路径通过：创建知识库 → 上传文档并等待 `READY` → 禁用一个分块并验证检索测试台不再命中 → 绑定到 Agent 并发布 → 调试对话返回带可核查引用的结果 → 注销重放被拒。
  - [x] 零泄露安全矩阵在 SQLite/H2/PostgreSQL 三套引擎全通过。

---

## 8. 多人并行指派建议

| 指派包 | 包含任务 | 主要独占目录 | 预留迁移号 | 协同约定 |
| --- | --- | --- | --- | --- |
| **包 A · 通用模型与入库内核** | AX-020、AX-021、AX-022、AX-023 | `agentx-knowledge`（新模块）、`agentx-core/knowledge`、`agentx-server/worker/ApprovalExpiryWorker`、`agentx-persistence-jdbc` | `V18` | 先冻结 `EmbeddingClient`/`Reranker`/`KnowledgeStore` 接口，再与包 B 并行 |
| **包 B · 混合检索与运行时 RAG** | AX-024、AX-025 | `agentx-core/knowledge/search`、`agentx-runtime-agentscope`、`agentx-protocol`、`agentx-core/agent` | `V19`、`V20` | 迁移号严格顺延（V18→V19→V20）；`knowledge_search` 严格复用既有 `ReadOnlyTool` 接口 |
| **包 C · 控制台治理、引用与 E2E** | AX-026、AX-027、AX-028 | `agentx-console`、`agentx-server/web/ConsoleKnowledge*`、`embed-sdk`、`scripts/` | 无 | API DTO 冻结后即可先基于 mock 并行开发页面，最后统一联调并跑 `verify-all.ps1 -Profile Full` |

## 9. 本轮验收清单

| 验收项 | 预期结果 | 证据形式 |
| --- | --- | --- |
| `openai-compatible` + Embedding/Rerank | 兼容网关正常路由，缺 Key/未知 provider/维度不一致 fail-fast | 回环桩单测 + 配置校验测试 |
| Durable 审批 TTL 过期调度 | 开启后超期 `PENDING` 自动过期、Run 失败、零写调用、默认仍关闭 | H2/SQLite/PG 测试 + 重启演练 |
| 文档解析安全与父子分块 | 支持 6 类格式；损坏/超大/XXE/ZIP 炸弹安全拒绝且不泄露正文 | `agentx-knowledge` 单测 |
| 混合检索准确性与 Pre-Filter 隔离 | BM25/向量/RRF/Rerank/父块回填生效；7 类越界场景严格 0 召回 | SQLite + H2 + PostgreSQL 测试 |
| Agent 版本固定绑定与引用脱敏 | 排队/发布切换不串库；`retrieval.completed` 与 `citations` 无敏感字段 | 运行时/API 集成测试 |
| 控制台治理与端到端 | 上传→分块启停编辑→检索测试→绑定发布→引用调试全通；无 `v-html`/XSS | Vitest + SDK 测试 + 真实浏览器 E2E |
| `verify-all.ps1 -Profile Full` | 全部必跑步骤通过、exit 0、`workspaceDirty=false` | `target/verification/<run>/summary.md` |

## 10. 本轮范围之外

- **`wl95` 真实业务试点（AX-004 / AX-009）**：等待外部测试环境地址/OpenAPI、最小权限账号与委派方案、真实模型 Key 就绪后再排期。
- GraphRAG / 知识图谱（Neo4j）、强制外部向量库/搜索引擎（Qdrant/Milvus/Elasticsearch/Redis）。
- Python `docreader` 微服务强制依赖、OCR 与 VLM 图片理解、外部文档源（飞书/Confluence/Notion/GitLab）自动同步、自维护 Wiki。
- 跨会话长期记忆、多 Agent 编排、可视化工作流、完整计费/账单、OIDC/SSO 集成与生产大规模压测（阶段六）。
