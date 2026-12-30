# 下一轮开发任务清单｜阶段七：大规模混合检索与多实例无状态闭环（v0.303）

2026-12-30 · 状态：**已完成并验收（选项 A，v0.303.0-SNAPSHOT，schema V24）** · 基线：`v0.302.0-SNAPSHOT`（`abda5f1`，schema V22） · [返回路线图](ROADMAP.md) · [上轮归档（v0.302）](iterations/v0.302-production-delivery.md) · [本轮归档（v0.303）](iterations/v0.303-stateless-oidc-pgvector-delivery.md)

> 本文档为正式可指派的下一轮任务清单，**不包含已实现代码**。按已确认的**选项 A（核心闭环，9～11 人日）**：执行 **M0 + M1 + M3**（`AX-037`～`AX-042`，schema **V23–V24**）；继续暂挂阶段二（`wl95` 真实业务试点）与远程文档解析器 SPI（原 M2 候选，留待后续按需启动）。全部任务均可在本地离线或 Docker 环境中可重复验收。执行人请按依赖、模块边界与验收标准逐项交付，每完成一项勾选并附测试/报告引用。

## 1. 目标与关键交付

1. **v0.302 遗留加固与真正无状态 OIDC（M0）**：将 OIDC 待完成事务迁入数据库（**V23** `agentx_oidc_auth_state`）并补齐浏览器绑定 Cookie（防 Login-CSRF）、多 `aud` 的 `azp` 校验与 `connectTimeoutMs` 接线；治理 `PgRunEventListener` 长期占用连接池连接问题并补 `UNLISTEN`；归档 `AGENTS.md` 早期条款使体积回落至 `<= 15 KB`。
2. **PostgreSQL 原生混合检索引擎（M1）**：基于 v0.302 压测暴露的客观瓶颈（`maxCandidates=5000` 在 11.2k 子块仅覆盖 44.6% 且按哈希任意截断），新增跨库兼容 `search_tokens` 列（**V24**）与可选 `agentx.knowledge.index.mode=pgvector`（`pgvector` HNSW + `tsvector`/GIN），严格保持单条 SQL Pre-Filter 隔离；通过对比压测实证尾部召回率从截断提升至 **100%**。
3. **Firefox 实机验收与全量发布门禁（M3）**：提供可选 Docker 化无头 Firefox 验收路径，拿到 `firefox=passed` 消除 `blocked`；撰写 ADR `0306`、升版 `0.303.0-SNAPSHOT`、同步顶层文档，跑通 `verify-all.ps1 -Profile Full`、无粘滞双实例 OIDC Compose 验收、V24 全表备份恢复与 `pgvector` 对比压测。

## 2. 里程碑与工期总表

| 里程碑 | 任务编号 | 优先级 | 预计人日 | 演示与交付结果 |
| --- | --- | --- | ---: | --- |
| **M0 · v0.302 遗留加固与真正无状态 OIDC** | AX-037、AX-038 | P0 | 2.5～3 | 共享 OIDC 事务表（**V23**）、Login-CSRF/azp/超时修复、PG LISTEN 连接治理、`AGENTS.md` 瘦身 |
| **M1 · PostgreSQL 原生混合检索引擎** | AX-039、AX-040 | P0 | 5～6 | `search_tokens`（**V24**）、可选 `pgvector`+`tsvector` SQL Pre-Filter 索引、10k→50k 召回与延迟对比报告 |
| **M3 · Firefox 实机验收与全量发布门禁** | AX-041、AX-042 | P0 | 1.5～2 | Firefox 真实 `passed` 证据、ADR `0306`、`0.303.0-SNAPSHOT` 升版、Full + OIDC Compose + 备份恢复 + 基准全绿 |

总计 **9～11 人日**（全部可在本地离线 / Docker 环境验证）。

**执行约束**：

- 严格遵守 [AGENTS.md](../AGENTS.md) 中的模块依赖方向与安全不变量。
- 数据库变更只追加向前迁移（**V23 → V24**），并在 `JdbcSchemaMigrator` 登记，绝不修改已发布迁移（V1–V22）；V11 校验和保持严格检查。
- 关键设计取舍记录新 ADR（**`architecture/0306-stateless-oidc-and-pgvector-hybrid-search.md`**）。
- 交付时将全部 9 个 Maven POM 升至 `0.303.0-SNAPSHOT`，同步 `README.md`、`CHANGELOG.md`、`architecture/CONFIGURATION.md`、`architecture/0035-acceptance-runbook.md`、`AGENTS.md`（保持 `< 20 KB`）与控制台侧栏横幅 `v0.303`。

---

## 3. M0 · v0.302 遗留加固与真正无状态 OIDC（P0，2.5～3 人日）

### AX-037 · 共享一次性 OIDC 事务存储（V23）与安全加固（2 人日）

- **前置依赖**：无。
- **涉及模块与迁移**：
  - `agentx-persistence-jdbc`：新增迁移 **`V23__oidc_auth_state.sql`** 并在 `JdbcSchemaMigrator` 登记。新建 `agentx_oidc_auth_state` 表（主键 `state_sha256`，字段 `nonce`、`code_verifier`、`redirect_uri`、`browser_binding_sha256`、`expires_at`；**绝不存明文 `state`、ID Token 或 Access Token**），跨 SQLite/H2/PostgreSQL 使用条件原子消费与单批有界过期清理，禁止 `SELECT ... FOR UPDATE`。
  - `agentx-core` / `agentx-persistence-jdbc`：新增 `OidcAuthStateStore` 端口、`InMemoryOidcAuthStateStore`（纯单测/默认回退）与 `JdbcOidcAuthStateStore`（生产共享存储）。
  - `agentx-server`：
    - `OidcConsoleAuthProvider` 接入 `OidcAuthStateStore`，回调先按 `state_sha256` 原子消费再发起任何网络调用。
    - `OidcConsoleAuthController` 发起 `/console/api/auth/oidc/login` 时下发短时 `HttpOnly` + `SameSite=Lax`（支持跨站回调）+ `Path=/console/api/auth/oidc`（HTTPS/强制时 `Secure`）浏览器绑定 Cookie；回调强制校验 `browser_binding_sha256` 一致并立即清除该 Cookie（防御 Login-CSRF）。
    - 修复 `OidcProviderClient` 构建 `HttpClient` 时 `.connectTimeout(...)` 误用 `requestTimeoutMs` 的缺陷，正确接线 `agentx.console.oidc.connect-timeout-ms`。
    - 补齐多受众 `aud` 数组时的 `azp` 校验（OIDC Core §3.1.3.7：多受众时必须存在 `azp` 且等于 `client-id`）。
- **契约与不可违背边界**：
  - 过期或已消费 `state` 一律返回 `401`；缺/错浏览器绑定 Cookie 一律拒绝且不泄露上游信息。
  - ID Token / Access Token 仍仅在内存验签读取，绝不落库、绝不写日志、绝不下发浏览器。
- **必补测试与退出证据**：
  - [x] `JdbcOidcAuthStateStoreTest`（H2 + SQLite）：2/2 通过，覆盖并发消费仅成功一次、过期拒绝、有界清理与库中无明文 `state`。
  - [x] `SchemaMigrationTest`：26/26 通过，覆盖全新库与 V22→V23（并含 V23→V24）升级。
  - [x] `OidcConsoleAuthTest`：17/17 通过，覆盖双实例共享存储跨实例回调、Login-CSRF 缺/错 Cookie 拒绝、多 `aud` 数组 `azp` 校验（缺失/错误拒绝、匹配通过）与 `connectTimeoutMs` 生效验证。
  - [x] `scripts/verify-docker-compose.ps1`：30/30 检查通过（`target/verification/docker/20261230-013248-9b4184a7/summary.md`），实例 A 发起 `/oidc/login`、实例 B 处理 `/oidc/callback` 成功建会话，绑定 Cookie 属性/清除与 V23 状态已消费均验证。

### AX-038 · `PgRunEventListener` 连接治理与 `AGENTS.md` 规则瘦身（0.5～1 人日）

- **前置依赖**：无。
- **涉及模块 / 文件**：
  - `agentx-server`：`PgRunEventListener` 停机归还连接前显式执行 `UNLISTEN`，并改为使用独立非池化直连或专用单连接（**不再长期借用业务 HikariCP 池连接**，避免 `leakDetectionThreshold` 误报与连接池挤压），完整保留有界退避重连、重连后重新 `LISTEN` 与非 PG 自动降级。
  - 文档：`AGENTS.md` 当前 **19,309 字节**，将早期已稳定细则无损归档至 `architecture/CONSTRAINTS_ARCHIVE.md`，使 `AGENTS.md` 控制在 **`<= 15 KB`**，同时保留全部核心不变量与当前版本约束。
- **必补测试与退出证据**：
  - [x] `PgRunEventListenerTest`（6/6）/ `PgNotifyEventWakeupTest`（真实 PG 16 通过）：验证业务 HikariCP 活跃借出数不被 `LISTEN` 长期占用、正常停机执行 `UNLISTEN` 且关闭连接、断连自动重连并恢复低延迟唤醒。
  - [x] 体积校验：`(Get-Item AGENTS.md).Length` = **15,246** 字节（<= 15,360；完整细则无损归档至 `architecture/CONSTRAINTS_ARCHIVE.md`）。

---

## 4. M1 · PostgreSQL 原生混合检索引擎（`pgvector` + `tsvector`，V24）（P0，5～6 人日）

### AX-039 · 混合检索下推端口与 PostgreSQL `pgvector` + `tsvector` 索引实现（3.5～4 人日）

- **前置依赖**：无（与 M0 并行时迁移号严格顺延 V23→V24）。
- **涉及模块与迁移**：
  - `agentx-core`：`KnowledgeSearchIndex` 扩展查询感知召回方法（接收 `queryVector`、`queryTerms`、`vectorTopK`、`lexicalTopK`），保留默认回退到 `findCandidates` 的实现以兼容 `jdbc` 模式及 SQLite/H2。
  - `agentx-persistence-jdbc`：
    - 新增跨库兼容迁移 **`V24__knowledge_search_tokens.sql`** 并在 `JdbcSchemaMigrator` 登记：在 `agentx_knowledge_chunk_index` 新增 `search_tokens TEXT` 列，持久化 `KnowledgeTokenizer` 产出的空格分词（天然支持中英文检索，SQLite/H2/PG 全兼容，不破坏 V11 校验和）。
    - 新增配置 `agentx.knowledge.index.mode`（默认 `jdbc`，可选 `pgvector`）以及 `pgvector` 维度与 HNSW 参数（`dimensions`、`hnsw-m`、`hnsw-ef-construction`、`ef-search`）。
    - 新增 `PgVectorSchemaInitializer`（仅 `mode=pgvector` 启用）：校验底层确为 PostgreSQL 且 `vector` 扩展可用（否则启动 **fail-fast**）；初始化 `agentx_knowledge_chunk_pgvector`（`chunk_id` 主键、`embedding vector(N)` + HNSW 余弦索引）及 `agentx_knowledge_chunk_index` 上基于 `to_tsvector('simple', COALESCE(search_tokens, ''))` 的 GIN 索引。
    - 实现 `PgVectorKnowledgeSearchIndex`：向量 Top-K（`<=>` 余弦距离，按需配置 `hnsw.iterative_scan` / 预过滤兜底以防高选择度过滤下的 ANN 欠召回）与全文 Top-K（`ts_rank_cd` + `@@`）两路查询**均必须在单条 SQL Pre-Filter 中强制执行全部安全谓词**（`tenant_id`、`workspace_id`、`agentx_knowledge_base_role`、`kbIds`、`ACTIVE` 知识库、`READY` 文档、父子 `enabled=TRUE`、`embedding_model`、`dimensions`、`content_sha256`），仅返回候选并集交由 `KnowledgeHybridSearcher` 做 RRF 融合、可选 Rerank 与父块预算裁剪；禁止未授权行进入任何排序或 JVM 内存。
    - 写入与重索引路径同步回填 `search_tokens` 与 `pgvector` 向量行；`mode=jdbc` 或 SQLite/H2 保持原行为零回归。
- **契约与不可违背边界**：
  - 未配置 `pgvector` 或在 SQLite/H2 上运行默认 `mode=jdbc` 时，不得依赖 `vector` 扩展或改变现有 Pre-Filter 行为。
  - 在 `mode=pgvector` 下若检测到非 PostgreSQL、缺少 `vector` 扩展或向量维度与配置不一致，启动必须 fail-fast，不得静默退回 `jdbc` 导致线上召回截断无感知。
  - `to_tsvector` 仅作用于 `search_tokens`（与原有分词一致），不得把敏感元信息混入索引文本；错误与日志不输出查询正文或分块内容。
- **必补测试与退出证据**：
  - [x] `SchemaMigrationTest`：26/26 通过，覆盖全新库与 V23→V24 升级（保留 V1–V22 校验和）。
  - [x] `PgVectorKnowledgeSearchIndexTest`（8/8，真实 `pgvector/pgvector:pg16`）/ `PgVectorSchemaInitializerFailFastTest`（2/2）：覆盖跨租户/跨工作区/角色不匹配/禁用父块/禁用子块/归档 KB 零泄露、中英文全文命中、>5000 子块尾部目标 **100%** 召回、重索引同步更新，以及非 PG/缺扩展/维度不匹配启动 fail-fast。

### AX-040 · 10k→50k 子块 `jdbc` vs `pgvector` 召回率与性能对比压测（1.5～2 人日）

- **前置依赖**：AX-039。
- **涉及模块 / 文件**：
  - 扩展 `scripts/verify-load-benchmark.ps1` 支持 `-IndexMode jdbc|pgvector`（`pgvector` 模式拉起 `pgvector/pgvector:pg16` 容器镜像，支持可配置语料规模以覆盖 10k+ 至更大档位）。
  - 新增**尾部目标确定性召回探针**：在 10k+（及可选大档位）合成语料中植入位于 `chunk_id` 哈希排序 **5000 之后**的已知目标文档，客观对比 `jdbc` 模式（44.6% 覆盖截断）与 `pgvector` 模式（100% 覆盖、尾部目标 100% 命中），产出脱敏对比基准报告（包含候选覆盖率、尾部召回率、p50/p95/p99 延迟与 JVM 堆内存峰值）。
- **硬门禁**：
  - `errorRate = 0`、`duplicateExecutions = 0`、`unauthorizedHits = 0`。
  - `pgvector` 模式尾部目标召回率 = **100%**。
- **退出证据**：
  - [x] `scripts/verify-load-benchmark.ps1 -IndexMode pgvector` 端到端通过并留存脱敏报告 `target/verification/20261230T013534Z-fde20322/benchmark.md`（11,212 子块、7 个尾部目标，尾部召回 **100%**、候选覆盖率 **100%**、`errorRate=0 (0/206)`）；`-IndexMode jdbc` 基线同期报告 `target/verification/20261230T013837Z-a74903fa/benchmark.md`（`maxCandidates=5000` 容量覆盖 44.6%、尾部召回 0%）。

---

## 5. M3 · Firefox 实机验收与 v0.303 全量发布门禁（P0，1.5～2 人日）

### AX-041 · Firefox 实机 / Docker 化跨引擎验收补齐（0.5～1 人日）

- **前置依赖**：无。
- **涉及模块 / 文件**：
  - 扩展 `scripts/verify-browser-embed-acceptance-matrix.ps1` 增加可选 `-UseDockerFirefox`（容器内运行无头 Firefox + Marionette 访问宿主机验收服务），与现有本机自动发现/`-FirefoxPath` 并存。
  - 保持未检测到本机 Firefox 且未启用 `-UseDockerFirefox` 时仍显式报告 `blocked`（绝不静默跳过）。
- **退出证据**：
  - [x] 浏览器矩阵在当前环境输出 `edge=passed chrome=passed firefox=passed`（`baseline,strict-csp`、`cspViolations=0`、`a11ySemantics=true`），Firefox 通过 `-UseDockerFirefox` 在容器内运行；证据 `target/browser-acceptance-matrix-summary.json` 与 `target/verification/20261230-012502-4504b149/13-browser-matrix.log`。

### AX-042 · ADR `0306`、升版 `0.303.0-SNAPSHOT` 与全量发布门禁（1 人日）

- **前置依赖**：AX-037～AX-041 全部合入。
- **涉及模块 / 文件**：
  - 新增 `architecture/0306-stateless-oidc-and-pgvector-hybrid-search.md`，记录共享 OIDC 事务表与 Login-CSRF/azp 加固、`PgRunEventListener` 连接治理、跨库 `search_tokens` + 可选 `pgvector`/`tsvector` SQL Pre-Filter 架构与 Docker Firefox 验收策略。
  - 全部 9 个 Maven POM 升至 `0.303.0-SNAPSHOT`；同步 `README.md`、`CHANGELOG.md`、`architecture/CONFIGURATION.md`、`architecture/0035-acceptance-runbook.md`、`AGENTS.md`（保持 `< 20 KB`）与控制台侧栏横幅 `v0.303`。
  - 更新 `scripts/verify-postgres-backup-restore.ps1` 必需表清单覆盖 **V1–V24**（29 张核心 `agentx_*` 表，含 `agentx_oidc_auth_state`；`pgvector` 启用时一并核对 `agentx_knowledge_chunk_pgvector`）。
- **退出证据**：
  - [x] `./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox` 全绿通过：**PASSED 14/14，exit 0，`workspaceDirty=false`**，报告 `target/verification/20261230-012502-4504b149/summary.md`（Manifest `0.303.0-SNAPSHOT`，含 Firefox `passed`）。
  - [x] `./scripts/verify-docker-compose.ps1`（含无粘滞会话跨双实例 OIDC 登录）通过：**30/30** 检查，`target/verification/docker/20261230-013248-9b4184a7/summary.md`。
  - [x] `./scripts/verify-postgres-backup-restore.ps1`（覆盖 V1–V24 全部必需表）通过：`discovered agentx_* tables: 29`、`schema version after restore=24`（Full 报告 `10-backup-restore.log`）。
  - [x] `./scripts/verify-load-benchmark.ps1 -IndexMode pgvector` 通过并留存脱敏对比报告：`target/verification/20261230T013534Z-fde20322/benchmark.md`（硬门禁 0 错误/0 重复/0 越权，pgvector 尾部目标与候选覆盖率均 100%）。
  - [x] 全仓 POM 均为 `0.303.0-SNAPSHOT`（9/9），控制台侧栏横幅为 `v0.303 · 无状态 OIDC`；剩余 `0.302.0-SNAPSHOT` 仅见于历史变更记录/验收记录（`CHANGELOG.md`、`architecture/0035-acceptance-runbook.md`、旧迭代归档）。

---

## 6. 多人并行指派建议

| 指派包 | 包含任务 | 主要独占目录 | 预留迁移号 | 协同约定 |
| --- | --- | --- | --- | --- |
| **包 A · OIDC 无状态加固与监听治理** | AX-037、AX-038 | `agentx-core/console/*`、`agentx-persistence-jdbc/*Oidc*`、`agentx-server/console/Oidc*`、`agentx-server/stream/PgRunEventListener*`、`scripts/verify-docker-compose.ps1`、`AGENTS.md` | `V23` | 先落 V23 共享表与接口契约，供 Compose 验收复用 |
| **包 B · `pgvector` + `tsvector` 检索与对比压测** | AX-039、AX-040 | `agentx-core/knowledge/search/*`、`agentx-persistence-jdbc/*Knowledge*`、`scripts/verify-load-benchmark*` | `V24` | 迁移号严格顺延（V23→V24）；先冻结 `KnowledgeSearchIndex` 查询感知接口 |
| **包 C · Firefox 验收与门禁收口** | AX-041、AX-042 | `scripts/verify-browser-*`、`scripts/verify-postgres-backup-restore.ps1`、`scripts/verify-all.*`、`architecture/0306-*` | 无 | `AX-041` 可全程并行；`AX-042` 在包 A/B 合入后升版并跑全量门禁 |

## 7. 本轮验收清单

| 验收项 | 预期结果 | 证据形式 |
| --- | --- | --- |
| 共享 OIDC 事务表（V23） | 并发消费仅成功一次、无明文 `state`/token、无粘滞跨双实例登录成功 | H2/SQLite/PG 单测 + 迁移测试 + `verify-docker-compose.ps1` |
| OIDC 安全修复 | `connectTimeoutMs` 生效、Login-CSRF 缺/错 Cookie 拒绝、多 `aud` 校验 `azp` | `OidcConsoleAuthTest` |
| PG `LISTEN` 连接治理与规则瘦身 | 不长期占用 HikariCP 池连接、停机执行 `UNLISTEN`、`AGENTS.md <= 15 KB` | `PgRunEventListenerTest`/`PgNotifyEventWakeupTest` + 文件体积检查 |
| `pgvector` + `tsvector`（V24） | 全安全谓词 SQL Pre-Filter 零泄露、中英文全文命中、尾部目标 100% 召回、异常 fail-fast | `SchemaMigrationTest` + `PgVectorKnowledgeSearchIndexTest` |
| `jdbc` vs `pgvector` 压测对比 | 0 错误/0 重复/0 越权；`pgvector` 覆盖率与尾部召回率均为 100% | `verify-load-benchmark.ps1 -IndexMode pgvector` 报告 |
| Firefox 跨引擎严格 CSP | `edge=passed chrome=passed firefox=passed`，`securitypolicyviolation=0` | `verify-browser-embed-acceptance-matrix.ps1` |
| V1–V24 全表备份恢复与 Full 门禁 | 29 张核心表（含 `pgvector` 表校验）一致；exit 0、`workspaceDirty=false` | `verify-postgres-backup-restore.ps1` + `target/verification/<run>/summary.md` |

## 8. 本轮范围之外

- **`wl95` 真实业务试点（AX-004 / AX-009）**：等待外部测试环境地址/OpenAPI、最小权限账号、用户委派方案与真实模型 Key 就绪后独立排期。
- **远程文档解析器 SPI（原 M2 候选）**：Docling / WeKnora `docreader` / OCR / VLM 图片理解适配器，留待后续按需启动。
- 多 Agent 编排、可视化工作流、跨会话长期记忆、完整计费/账单结算与在线用户自助注册中心。
