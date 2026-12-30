# 0306 · 无状态 OIDC、PostgreSQL 混合检索与 Docker Firefox 验收

- 日期：2026-12-30
- 状态：已接受
- 版本：v0.303（schema V23/V24）
- 范围：AX-037～AX-042

## 背景

v0.302 的控制台 OIDC 已具备 Authorization Code + PKCE S256、JWKS 验签与角色映射，但待完成的
授权事务仍保存在单个实例内存中，多实例部署需要会话粘滞；登录发起与回调之间没有浏览器绑定，
多受众 `aud` 的 `azp` 校验缺失，`connectTimeoutMs` 也被误接到了请求超时。`PgRunEventListener`
长期借用业务 HikariCP 连接执行 `LISTEN`，既占用连接池又容易触发泄漏检测。知识库检索的
`maxCandidates=5000` 在 11.2k 子块上只覆盖 44.6%，按哈希任意截断会导致尾部目标不可召回。
浏览器矩阵已有 Edge/Chrome 与本地 Firefox 路径，但未安装 Firefox 的环境只能留下
`firefox=blocked`，缺少可重复的跨引擎证据。

本轮（阶段七）交付 M0（AX-037/038，V23 与连接治理）、M1（AX-039/040，V24 与可选
`pgvector`/`tsvector`）与 M3（AX-041/042，Docker Firefox 验收与版本/文档收口），仍不引入远程
文档解析器，也不启动 `wl95` 真实业务试点。

## 决策 1：共享一次性 OIDC 事务（V23）与 Login-CSRF/`azp`/超时加固

- 新增 V23 `agentx_oidc_auth_state`：主键 `state_sha256`，字段 `nonce`、`code_verifier`、
  `redirect_uri`、`browser_binding_sha256`、`expires_at`，并建立 `expires_at` 索引。
  `state` 与浏览器绑定值都只以 SHA-256 摘要落库，**不保存明文 `state`、ID Token 或 Access
  Token**；迁移只追加，不修改 V1–V22。
- `agentx-core` 定义 `OidcAuthStateStore` 端口；`InMemoryOidcAuthStateStore` 仅用于单测/默认
  回退，生产装配 `JdbcOidcAuthStateStore`。保存时写入新事务并执行有界过期清理与数量上限内的
  最旧记录驱逐；消费时先按 `state_sha256` 读取，再执行单条条件
  `DELETE ... WHERE state_sha256 = ? AND expires_at > ?`，并发回调只有一次删除成功，不依赖
  `SELECT ... FOR UPDATE`。`cancel` 仅在绑定摘要匹配且未过期时删除。过期、重放或并发失败一律
  `401`。
- Login-CSRF 绑定：`GET /console/api/auth/oidc/login` 生成随机浏览器绑定值，写入
  `HttpOnly`、`SameSite=Lax`（跨站 IdP 回调需要发送）、`Path=/console/api/auth/oidc` 的
  `agentx_oidc_binding` Cookie（HTTPS 或强制安全时 `Secure`），有效期等于 `state-ttl-seconds`。
  回调把 Cookie 值的 SHA-256 与 `browser_binding_sha256` 比对；缺失/错误立即拒绝，且不泄露
  上游信息。无论回调成功、失败还是拒绝，都先下发 `Max-Age=0` 清除该 Cookie。`OidcConsoleAuthProvider`
  在发起任何网络调用（包括 token 交换）之前原子消费 `state`。
- `OidcProviderClient` 构建 `HttpClient` 时把 `agentx.console.oidc.connect-timeout-ms`
  （默认 3000ms）正确接到 `.connectTimeout(...)`；`request-timeout-ms`（默认 5000ms）继续作为
  请求超时，两者独立且有界。多受众 `aud` 数组时必须存在 `azp` 且等于配置的 `client-id`
  （OIDC Core §3.1.3.7），缺失/不等即拒绝；单受众保持原有行为。
- ID Token / Access Token 仍只在内存中验签和读取 claim，绝不落库、写日志或下发浏览器；OIDC
  仍只建立 `ADMIN` 会话，独立审批人 Cookie/凭据边界不变；V16 会话 Cookie 仍为 `HttpOnly`、
  `SameSite=Strict`、`Path=/console`。
- 多实例不再要求粘滞会话：实例 A 发起登录、实例 B 处理回调可以成功（`verify-docker-compose.ps1`
  的无粘滞跨实例 OIDC 登录检查）。

## 决策 2：`PgRunEventListener` 专用连接与 `UNLISTEN`

- `agentx.events.pg-notify.enabled=true` 且底层确为 PostgreSQL 时，监听器改用**独立非池化直连**
  （守护线程 + 专用 `Connection`），不再长期借用业务 HikariCP 池连接；业务连接池的活跃借出数
  不因 `LISTEN` 增加，也不触发 `leakDetectionThreshold` 误报。
- 停机时先显式执行 `UNLISTEN`（如 `UNLISTEN *`），再关闭专用连接；断连后按有界退避重连，
  重连成功后重新 `LISTEN`；非 PostgreSQL、监听失败或断连期间自动退化/回退到既有数据库轮询，
  事件零丢失、SSE 契约不变（先读状态，再读持久事件；通知只作延迟提示）。
- `NOTIFY agentx_run_event` 仍与事件同事务提交，payload 仍只含 `run_id`，不包含事件正文、增量
  或提示词。开关默认仍为 `false`。

## 决策 3：跨库 `search_tokens`（V24）

- V24 只在 `agentx_knowledge_chunk_index` 上追加 `search_tokens TEXT`（可空）。SQLite、H2 与
  PostgreSQL 共用同一列与同一 `KnowledgeTokenizer` 产出的空格分词，天然覆盖中英文检索，不
  引入 PostgreSQL 专有类型；V1–V22 迁移与 V11 校验和保持不变。
- 写入与重索引路径同步回填 `search_tokens`；默认 `jdbc` 模式继续使用既有候选扫描与 Pre-Filter，
  不依赖该列。`pgvector` 模式启动时由 `PgVectorSchemaInitializer` 对历史行做一次回填。

## 决策 4：可选 `pgvector` + `tsvector` SQL Pre-Filter

- 配置 `agentx.knowledge.index.mode` 默认 `jdbc`，可选 `pgvector`；`pgvector` 下提供
  `agentx.knowledge.index.dimensions`（必须为正且等于当前 Embedding 客户端维度）、
  `hnsw-m`（默认 16）、`hnsw-ef-construction`（默认 64）、`ef-search`（默认 100）、
  `iterative-scan`（默认 true）、`max-scan-tuples`（默认 20000）与 `exact-fallback`
  （默认 true）。`jdbc` 模式与 SQLite/H2 零回归，不加载 `vector` 扩展。
- `PgVectorSchemaInitializer` 仅在 `mode=pgvector` 时构造并在启动阶段执行：校验底层确为
  PostgreSQL、`vector` 扩展可用并可启用、配置维度为正且与 Embedding 客户端维度一致、既有
  向量列类型与配置一致；任一不满足立即 **fail-fast**，绝不静默退回 `jdbc`。校验通过后创建
  `agentx_knowledge_chunk_pgvector`（`chunk_id` 主键、`embedding vector(N) NOT NULL`）、基于
  `vector_cosine_ops` 的 HNSW 余弦索引，以及 `agentx_knowledge_chunk_index` 上
  `to_tsvector('simple', COALESCE(search_tokens, ''))` 的 GIN 索引，并回填历史 `search_tokens`
  与向量行。
- `PgVectorKnowledgeSearchIndex` 向量路使用 `<=>` 余弦距离取 Top-K，全文路使用 `ts_rank_cd`
  与 `@@` 取 Top-K。**两路查询都必须在单条 SQL 内强制全部安全谓词**：`tenant_id`、
  `workspace_id`、`agentx_knowledge_base_role`、`kbIds`、`ACTIVE` 知识库、`READY` 文档、
  父子分块 `enabled=TRUE`、`embedding_model`、`dimensions` 与 `content_sha256`。SQL 只返回
  候选并集，交给 `KnowledgeHybridSearcher` 做 RRF 融合、可选 Rerank 与父块预算裁剪；未授权
  或禁用行绝不进入任何排序，也不进入 JVM 内存。
- ANN 欠召回兜底：pgvector 0.8+ 且启用 `iterative-scan` 时在事务内设置
  `hnsw.iterative_scan='relaxed_order'`、`hnsw.max_scan_tuples` 与 `hnsw.ef_search`；当近似
  结果不足 Top-K 且 `exact-fallback=true` 时，在同一安全谓词下以事务内禁用索引扫描的精确
  余弦排序补齐。高选择度过滤下不依赖 ANN 一定召回。
- 写入与重索引路径同步维护 `pgvector` 向量行。`to_tsvector` 只作用于 `search_tokens`（分词语料），
  不把敏感元信息混入索引文本；错误与日志不输出查询正文或分块内容。
- 压测脚本扩展 `-IndexMode jdbc|pgvector`：`pgvector` 模式默认使用 `pgvector/pgvector:pg16`
  镜像（`-PostgresImage` 可覆盖），`-KnowledgeDocuments`/`-KnowledgeTailTargetDocuments`
  控制语料规模与尾部目标数量；在 10k+ 子块语料中植入位于 `chunk_id` 哈希排序 5000 之后的
  已知目标，对比 `jdbc` 的截断覆盖与 `pgvector` 的 100% 尾部召回，并输出脱敏报告（候选
  覆盖率、尾部召回率、p50/p95/p99 延迟与 JVM 堆峰值），硬门禁仍为 `errorRate=0`、
  `duplicateExecutions=0`、`unauthorizedHits=0` 与 `pgvector` 尾部召回率 100%。

## 决策 5：Docker 化 Firefox 跨引擎验收

- `scripts/verify-browser-embed-acceptance-matrix.ps1` 新增可选 `-UseDockerFirefox` 与
  `-FirefoxImage`（默认 `agentx-firefox-esr:bookworm`）。优先级：显式 `-FirefoxPath` > Docker
  （仅在未提供 `-FirefoxPath` 且开启开关时）> 本机自动发现 > `blocked`。显式 `-FirefoxPath`
  缺失时仍报告 `blocked`，**绝不会被 Docker 静默替换**；未提供本机 Firefox 且未开启开关时仍
  显式输出 `firefox=blocked` 与提示，不静默跳过。开启 Docker 但引擎/镜像不可用属于 `failed`，
  使矩阵非零退出。
- 默认镜像由 `embed-sdk/acceptance/firefox/Dockerfile` 在首次需要时自动构建：
  `debian:bookworm-slim` + `firefox-esr` + `socat`。非默认镜像须已在本地或可拉取，并兼容相同
  入口参数（镜像内以 `firefox-esr "$@"` 运行）；镜像不包含应用代码、密钥或 token。
- 宿主 Node 验收器以 `docker run --rm --name agentx-firefox-<random>` 启动容器：临时 profile
  以 bind mount 挂到 `/profile`，Marionette 以随机宿主端口发布到容器 `2828`，`--add-host=host.docker.internal:host-gateway`
  使容器在 Docker Desktop 与 Linux 引擎上都能解析宿主机，并设置 `--shm-size=256m`、`HOME=/tmp`
  与测试容器内的 Firefox 沙箱禁用环境变量。镜像入口在后台启动
  `socat TCP-LISTEN:2828,fork,reuseaddr TCP:127.0.0.1:2829`，再 `exec firefox-esr`；`user.js`
  设置 `marionette.port=2829`、`network.proxy.type=0` 等最小 prefs。Marionette 默认只监听
  容器回环，socat 仅转发本机验收流量。
- 页面与 API 的浏览器可见地址改为 `http://host.docker.internal:<port>`：静态页 origin、页面
  fragment 中的 `baseUrl` 与严格 CSP 的 `connect-src` 都使用容器可见地址；宿主 Node 的 token
  签发仍走 `127.0.0.1`。验收服务 CORS 同时允许 `127.0.0.1` 与 `host.docker.internal` 两个
  精确 origin；仅容器模式把静态服务器绑定到宿主机接口（本地模式仍只监听 `127.0.0.1`）。
  宿主在 socat 已接受但 Firefox 尚未监听时会重试 Marionette 握手，直到 Firefox 应答或超时。
- 清理：`finally` 中先尝试 `WebDriver:DeleteSession`、关闭 socket，再显式
  `docker rm -f <name>`，必要时结束 docker CLI 进程，最后删除临时 profile；容器另带本次
  验收的随机 run id label，`verify-browser-embed-acceptance.ps1` 在自身 `finally` 中按该
  label 再做一次 `docker rm -f`，覆盖 Node 进程被外部中断的情况。失败或超时的 Firefox 不会
  留在后台。token 仍只出现在 URL fragment 并在页面读取后清除；docker 参数/环境不含 admin
  key、token 或签名密钥（Node 启动 docker CLI 前还会从继承环境中剔除 `AGENTX_*`），Node
  验收器仍检查结果文本不含这些敏感值。
- Firefox 使用 Marionette，没有 CDP 无障碍树；其页面已做 DOM ARIA 断言，输出
  `a11ySemantics=true` 与 `axTreeSemanticsNote=...`（不冒充 Chromium 的 AX 树）。矩阵对每个
  浏览器检查 `baseline`、`strict-csp`、`cspHeaderStrict=true`、`cspViolations=0`；
  `BROWSER MATRIX STATUS: edge=passed chrome=passed firefox=passed`。
- 摘要 `target/browser-acceptance-matrix-summary.json` 增加每浏览器 `mode`（`local`/`docker`）
  与 `image`，以及顶层 `dockerFirefox`、`firefoxMode`、`firefoxImage`；`requiredBrowsers` 为
  `edge`、`chrome`，当 Firefox 实际 `passed` 或请求了 Docker Firefox 时追加 `firefox`。每个
  浏览器仍保留自己的日志路径。
- `scripts/verify-all.ps1 -Profile Full` 透传 `-UseDockerFirefox` 与可选 `-FirefoxImage` 到
  矩阵（新增同名参数），Full 可在无本机 Firefox 时得到真实 `firefox=passed`；未启用且无本机
  Firefox 时 Firefox 仍是信息性 `blocked`，不阻塞门禁；Edge/Chrome 仍为硬性要求。
  `verify-all.tests.ps1` 增加 Docker Firefox 接线断言。

## 备选方案与取舍

- **OIDC 事务继续放内存 + 负载均衡粘滞**：拒绝。扩容、故障转移或滚动发布都会让回调落到
  错误实例；共享表与 `state_sha256` 原子消费在三种数据库上同码实现。
- **自包含签名 state Cookie**：拒绝。需要额外签名密钥与完整性保护，且 `nonce`/`code_verifier`
  等材料会暴露给浏览器；服务端一次性消费更易审计与失效。
- **`SELECT ... FOR UPDATE` 消费事务**：拒绝。SQLite 不支持且与项目既有跨库条件更新约定
  冲突；条件 `DELETE` 已能保证并发只成功一次。
- **用 `SameSite=Strict` 的绑定 Cookie**：拒绝。IdP 回调是跨站顶层 GET，Strict Cookie 不会
  被发送；改用 `Lax` + 受限 `Path` + `HttpOnly` + `state`/绑定双校验，并在每次回调后清除。
- **LISTEN 继续借用 HikariCP 连接**：拒绝。长生命周期借出占用连接池并触发泄漏告警；独立
  直连的成本仅是每实例一条连接，且不改变业务连接池配置。
- **引入独立向量数据库（Qdrant/Milvus 等）**：拒绝。需要新基础设施与第二套授权过滤，无法
  与关系数据在单条 SQL 中共同执行安全谓词；`pgvector` 复用现有 PostgreSQL 与备份路径。
- **始终启用 `pgvector`**：拒绝。SQLite/H2 与未安装扩展的环境必须保持 `jdbc` 默认；仅在显式
  配置时启用，且不可用时 fail-fast。
- **把安全过滤留在 JVM 或先 ANN 后过滤**：拒绝。未授权/禁用行不得进入排序、候选集或内存；
  预过滤必须在每条 SQL 内完成。
- **只用 HNSW 近似结果**：拒绝。高选择度过滤下 ANN 可能欠召回；保留事务内精确兜底并允许
  调整 `ef-search`/`max-scan-tuples`。
- **Selenium/geckodriver 镜像或 Playwright 的 Firefox 构建**：拒绝。前者引入额外协议服务与
  体积，后者是带私有协议的定制构建；现有零依赖 Marionette 客户端可直接驱动 Debian
  `firefox-esr`，不新增 npm 依赖。
- **容器使用 host 网络或只绑定宿主机回环**：拒绝。host 网络在 Docker Desktop 上不可移植；
  仅绑定 `127.0.0.1` 时容器无法通过 `host.docker.internal` 访问。采用端口映射 + socat 中继
  并仅在容器模式暴露静态服务接口。
- **用 Docker Chrome 代替 Firefox**：拒绝。缺少的是 Firefox 引擎证据，Edge/Chrome 已在宿主
  本机运行；Docker 路径只服务 Firefox。

## 后果与风险

- OIDC 事务表现在是所有实例共享的登录关键路径：数据库不可用时 OIDC 登录 fail-closed；表只保留
  待完成事务，`expires_at` 索引与保存/回调时的有界清理控制规模。`max-pending-states` 仍保留
  在内存实现与保存驱逐逻辑中。`nonce`/`code_verifier` 属于服务端待完成事务材料，表内不留
  明文 `state`/绑定值，更不保存任何 token。
- OIDC 回调用 `SameSite=Lax` 的专用 Cookie 依赖 IdP 使用顶层 GET 重定向（标准授权码流程）；
  若部署在会改写 Cookie 属性的反代之后，需要保证 `Path`/`SameSite` 不被剥离。绑定 Cookie
  在每次回调（含错误）后清除，失败登录需重新发起。
- `PgRunEventListener` 增加每实例一条专用数据库连接；连接参数来自现有数据源配置，不新增
  凭据来源。`LISTEN/NOTIFY` 本身不保证消息持久化，仍以轮询作为正确性兜底。
- V24 为可空列，升级是向前兼容的；历史行在 `pgvector` 模式首次启动时回填，`jdbc` 模式不依赖
  该列。`pgvector` 模式需要数据库安装/允许创建 `vector` 扩展、配置的 `dimensions` 必须与
  Embedding 客户端一致；HNSW 构建与回填会增加首次启动开销。pgvector 0.8 以下不支持迭代扫描，
  由精确兜底保证召回（延迟可能上升）。
- 备份恢复清单升级为 V1–V24 的 29 张核心表（含 `agentx_oidc_auth_state`）；
  `agentx_knowledge_chunk_pgvector` 是可选表，`jdbc` 模式下不存在，`pgvector` 模式下由同一
  `agentx_*` 发现查询覆盖并核对其行数。
- Docker Firefox 首次构建/拉取镜像需要网络（Debian apt 或镜像仓库），后续运行可离线复用本地
  镜像；Debian 仓库版本变化会改变 `firefox-esr` 小版本，但验收只依赖 Marionette 与标准 Web
  平台行为。Linux 引擎依赖 `--add-host` 提供的 `host-gateway`；宿主防火墙需允许容器到
  随机发布端口与验收 API 端口的连接。镜像内 Firefox 沙箱与 Docker 默认 seccomp 的冲突通过
  仅用于验收容器的环境变量规避；该容器不承载生产流量。Windows 路径 bind mount 由 Docker
  Desktop 处理，清理时若仍有文件句柄会重试删除临时 profile。
- 本方案不覆盖 Safari，也不把 Firefox 的 DOM ARIA 断言描述为 CDP AX 树验收；真实外部 MCP/
  业务系统与 `wl95` 试点仍不在本轮范围。

## 安全不变量

1. `agentx_oidc_auth_state` 只存 `state`/浏览器绑定值的 SHA-256 摘要与服务端待完成事务材料，
   不存明文 `state`、ID Token、Access Token 或授权码；token 仅在内存处理，不写日志、不落库、
   不下发浏览器。
2. OIDC 回调在任何上游网络调用前原子消费 `state`；过期、重放、缺/错浏览器绑定 Cookie 一律
   拒绝且不泄露上游信息；每次回调都清除绑定 Cookie。
3. 多受众 `aud` 必须通过 `azp == client-id` 校验；`connect-timeout-ms` 真正作用于连接阶段。
4. OIDC 只签发 `ADMIN` 会话，不能访问审批人路由或签发 `approver` token；管理员/审批人边界
   仍由独立 Cookie 与凭据 enforced。
5. `PgRunEventListener` 不长期借用业务 HikariCP 连接；停机执行 `UNLISTEN` 后关闭；`NOTIFY`
   payload 只含 `run_id`；非 PG/故障时回退轮询且不丢事件。
6. 迁移只追加 V23/V24，不修改已发布迁移或 V11 校验和。
7. `mode=jdbc`（以及 SQLite/H2）行为不变；`mode=pgvector` 在非 PostgreSQL、缺少 `vector` 扩展、
   维度不匹配或向量列不一致时启动 fail-fast，不静默回退。
8. `pgvector` 与 `tsvector` 的每条查询都在单条 SQL 中强制全部安全谓词；未授权、禁用或未就绪
   的行不进入候选、排序或 JVM；错误与日志不包含查询正文或分块内容。
9. 浏览器验收沿用 token 只在 fragment、页面读取后清除、结果脱敏检查；容器参数/环境/镜像
   不含 admin key 或 token；Firefox 失败、超时或成功都清理容器与临时 profile；显式
   `-FirefoxPath` 的失败不被 Docker 掩盖，`blocked` 不记为通过。

## 测试与验收

- M0（AX-037/038）：`JdbcOidcAuthStateStoreTest`（H2+SQLite：并发消费仅一次、过期拒绝、有界
  清理、库中无明文 `state`）、`SchemaMigrationTest`（全新库与 V22→V23）、
  `OidcConsoleAuthTest`（跨实例回调、Login-CSRF 缺/错 Cookie、多 `aud` 的 `azp`、连接超时
  接线）、`PgRunEventListenerTest`/`PgNotifyEventWakeupTest`（不占业务连接池、停机 `UNLISTEN`、
  断连重连）与 `verify-docker-compose.ps1` 的无粘滞跨双实例 OIDC 登录。
- M1（AX-039/040）：`SchemaMigrationTest`（V23→V24）、`PgVectorKnowledgeSearchIndexTest`
  （受 `AGENTX_PG_TEST_URL` 与 `pgvector` 扩展门控：隔离零泄露、中英文全文、>5000 子块尾部
  100% 召回、重索引同步、fail-fast）与 `verify-load-benchmark.ps1 -IndexMode pgvector`
  （硬门禁与脱敏 `benchmark.md|json`）。
- M3（AX-041/042）：`pwsh -NoProfile -File scripts/verify-browser-embed-acceptance-matrix.ps1
  -UseDockerFirefox` 输出 `BROWSER MATRIX STATUS: edge=passed chrome=passed firefox=passed`，
  每浏览器均覆盖 `baseline`/`strict-csp` 且 `cspViolations=0`、`a11ySemantics=true`；摘要
  `target/browser-acceptance-matrix-summary.json` 记录 `firefoxMode=docker`、
  `firefoxImage=agentx-firefox-esr:bookworm` 与 `requiredBrowsers=[edge,chrome,firefox]`；
  `verify-all.tests.ps1` 覆盖 `-UseDockerFirefox`/`-FirefoxImage` 透传；备份恢复清单覆盖
  V1–V24 的 29 张核心表；9 个 Maven POM 升至 `0.303.0-SNAPSHOT`，控制台横幅为 `v0.303`。
  合并 M0/M1 后的最终 `verify-all.ps1 -Profile Full`、OIDC Compose、V24 备份恢复与
  `pgvector` 基准以主分支收口记录为准。
