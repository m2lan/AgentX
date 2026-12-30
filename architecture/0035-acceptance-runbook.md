# 验收运行手册与当前状态（v0.303）

- 日期：2026-12-29（历史记录保留原日期）
- 范围：真实 AgentScope 模型、真实 MCP 服务器、真实业务系统连接器的在线验收；以及可重复的本地自动化基线。
- 结论：**本地自动化、回环 HTTP smoke、官方 MCP SDK 本地协议验收、按用户 OAuth 授权码本地流程、真实 AgentScope 在线模型 qwen-plus 验收、真实模型经 AgentScope 调用官方 SDK 本地 MCP 只读工具的工具链，以及 Docker PostgreSQL 16 实库全套验收均已跑通；真实外部 MCP 服务器与真实业务系统验收仍未完成，阻塞原因见下表。** 本文件记录如何解除阻塞并复跑，不把 Echo、回环 fake、本地 SDK 对端或 loopback OAuth provider 描述为真实外部业务系统/真实互联网 OAuth 提供商。

## v0.303 验收状态（2026-12-30）

本轮 M0（AX-037/038）、M1（AX-039/040）与 M3（AX-041/042）已全部交付并在合并树完成验收：
`verify-all.ps1 -Profile Full -UseDockerFirefox` **PASSED 14/14（exit 0，`workspaceDirty=false`，
`0.303.0-SNAPSHOT`，提交 `f84e9ac`）**，报告 `target/verification/20261230-012502-4504b149/summary.md`；
下列专项命令均复跑通过。各节历史记录中的版本号（如 `0.302.0-SNAPSHOT`、`v0.302`）保留为当时的
验收事实，不代表当前版本。

| 验收项 | 状态 | 证据/命令 |
|---|---|---|
| Docker Firefox 跨引擎矩阵（AX-041） | 通过 | 无本机 Firefox 的 Windows 环境执行 `pwsh -NoProfile -File scripts/verify-browser-embed-acceptance-matrix.ps1 -UseDockerFirefox`，exit 0；输出 `BROWSER MATRIX STATUS: edge=passed chrome=passed firefox=passed`、`BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome, firefox`。Edge/Chrome 本机运行，Firefox 在 `agentx-firefox-esr:bookworm` 容器运行（`browserContainer=docker`、`browserImage=agentx-firefox-esr:bookworm`）；每浏览器覆盖 `baseline`、`strict-csp`，`cspHeaderStrict=true`（strict-csp）、`cspViolations=0`、`a11ySemantics=true`，Firefox 注明 `axTreeSemanticsNote=Firefox run uses DOM ARIA assertions; CDP AX tree is Chromium-only`。摘要 `target/browser-acceptance-matrix-summary.json`：`requiredBrowsers=[edge,chrome,firefox]`、`dockerFirefox=true`、`firefoxMode=docker`、`browsers[firefox].status=passed`、`exitCode=0`；日志 `target/browser-acceptance-matrix-{edge,chrome,firefox}.log`。 |
| 合并 OIDC/Login-CSRF 与无粘滞跨实例（AX-037） | 通过 | `./scripts/verify-docker-compose.ps1` **30/30** 检查通过（`target/verification/docker/20261230-013248-9b4184a7/summary.md`）：实例 A 发起 `/console/api/auth/oidc/login`，实例 B 处理回调成功建会话，无粘滞会话；绑定 Cookie 属性/清除与 V23 状态仅哈希/已消费均核对。单测 `OidcConsoleAuthTest` **17/17**、`JdbcOidcAuthStateStoreTest` **2/2**（H2+SQLite）、`SchemaMigrationTest` **26/26**（V22→V23、V23→V24）。 |
| PG `LISTEN` 连接治理（AX-038） | 通过 | `PgRunEventListenerTest` **6/6** 与真实 PG 16 `PgNotifyEventWakeupTest`：业务 HikariCP 活跃借出数不因 `LISTEN` 增加、停机执行 `UNLISTEN` 后关闭、断连重连恢复低延迟唤醒；`agentx.events.pg-notify.enabled` 默认 false；`AGENTS.md` 体积 **15,246** 字节。 |
| `search_tokens` 与 `pgvector`/`tsvector`（AX-039） | 通过 | `SchemaMigrationTest` **26/26**；真实 `pgvector/pgvector:pg16` 上 `PgVectorKnowledgeSearchIndexTest` **8/8**、`PgVectorSchemaInitializerFailFastTest` **2/2**（均 0 skipped，另有普通 `postgres:16-alpine` 缺扩展分支），覆盖隔离零泄露、中英文全文、>5000 子块尾部 100% 召回、重索引同步与非 PG/缺扩展/维度不匹配 fail-fast。 |
| `jdbc` vs `pgvector` 基准（AX-040） | 通过 | `./scripts/verify-load-benchmark.ps1 -IndexMode pgvector`：11,212 子块中选中 7 个 `chunk_id` 排名 >5000 的尾部目标，尾部召回 **100%**、候选覆盖 **100%**、`errorRate=0 (0/206)`、`duplicateExecutions=0`、`unauthorizedHits=0`；检索 p50/p95/p99 **842.82/3051.76/3063.15 ms**、JVM 堆峰值 **435.8 MB**；`jdbc` 模式容量覆盖 **44.6%**。脱敏报告 `target/verification/20261230T013534Z-fde20322/benchmark.md` 与 `benchmark.json`。 |
| V1–V24 全表备份恢复（AX-042） | 通过 | Full 内 `./scripts/verify-postgres-backup-restore.ps1`：`discovered agentx_* tables: 29 (required V1-V24 set: 29)`、`schema version after restore=24`、每表行数一致（`target/verification/20261230-012502-4504b149/10-backup-restore.log`）；`agentx_knowledge_chunk_pgvector` 仅在 `pgvector` 模式存在时由 `agentx_*` 动态发现并核对行数。 |
| 版本、横幅与文档（AX-042） | 通过 | 9 个 Maven POM 均为 `0.303.0-SNAPSHOT`；控制台横幅 `v0.303 · 无状态 OIDC`；新增 [ADR 0306](0306-stateless-oidc-and-pgvector-hybrid-search.md)；`README.md`/`CHANGELOG.md`/`architecture/CONFIGURATION.md` 已同步；`verify-all.tests.ps1` **5** 项通过（含 `-UseDockerFirefox`/`-FirefoxImage` 透传）；控制台 Vitest **47/47**、typecheck、build 通过；`embed-sdk` 单测与 typecheck 通过。 |
| Full 全量门禁（AX-042） | 通过 | `./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox` **PASSED 14/14，exit 0，`workspaceDirty=false`**（`0.303.0-SNAPSHOT`，提交 `f84e9ac`），报告 `target/verification/20261230-012502-4504b149/summary.md`；含 Maven/控制台/embed-sdk/Node、PostgreSQL 16 实库、29 张表备份恢复（schema V24）、MCP SDK、管理观测、三引擎严格 CSP 矩阵与控制台 E2E。 |

### v0.303 新增/更新验收命令

```powershell
# 1) 无粘滞跨双实例 OIDC（使用随机合成密钥，末尾 down -v 清理）
./scripts/verify-docker-compose.ps1

# 2) V1–V24 备份/恢复（含 V23 共享 OIDC 表；pgvector 模式下可选表一并核对）
./scripts/verify-postgres-backup-restore.ps1

# 3) 10k→更大语料 jdbc vs pgvector 对比压测（pgvector 模式拉取 pgvector/pgvector:pg16；
#    -KnowledgeDocuments / -KnowledgeTailTargetDocuments 控制语料规模与尾部目标）
./scripts/verify-load-benchmark.ps1 -IndexMode pgvector

# 4) 真实无头 Firefox 容器验收（Edge/Chrome 仍必需；缺 Firefox 且未启用时显式 blocked）
./scripts/verify-browser-embed-acceptance-matrix.ps1 -UseDockerFirefox
#    可选自定义镜像（需兼容 Dockerfile 入口参数）
./scripts/verify-browser-embed-acceptance-matrix.ps1 -UseDockerFirefox -FirefoxImage agentx-firefox-esr:bookworm

# 5) Full 全量门禁并透传 Docker Firefox
./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox
./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox -FirefoxImage agentx-firefox-esr:bookworm
```

- Docker Firefox 的默认镜像在缺失时由矩阵脚本从 `embed-sdk/acceptance/firefox/Dockerfile`
  自动构建（`debian:bookworm-slim` + `firefox-esr` + `socat`；首次需要网络访问 Debian 仓库）；
  非默认 `-FirefoxImage` 需本地已有或可拉取。容器以 `docker run --rm` 启动，临时 profile
  bind mount 到 `/profile`，随机宿主端口映射到容器 `2828`，socat 转发到 Firefox
  `127.0.0.1:2829` 的 Marionette；`--add-host=host.docker.internal:host-gateway` 使宿主机在
  Docker Desktop 与 Linux 引擎上均可从容器访问。失败/超时也会在 `finally` 中
  `docker rm -f` 并删除临时 profile；参数/环境/镜像不含 admin key、token 或签名密钥。
- 显式 `-FirefoxPath` 始终优先：路径缺失仍报告 `blocked`，**不会**被 `-UseDockerFirefox`
  静默替换；未启用 `-UseDockerFirefox` 且未检测到本机 Firefox 时同样显式 `blocked`（信息性，
  不阻塞矩阵），不会静默跳过。开启 `-UseDockerFirefox` 但 Docker 引擎/镜像不可用是 `failed`
  并使矩阵非零退出。
- 矩阵摘要的 `requiredBrowsers` 为 `edge`、`chrome`，当 Firefox 实际 `passed` 或请求了 Docker
  Firefox 时追加 `firefox`；摘要还包含每个浏览器的 `mode`/`image` 与顶层
  `dockerFirefox`/`firefoxMode`/`firefoxImage`。
- 备份恢复清单升级到 V1–V24 的 29 张核心表（新增 `agentx_oidc_auth_state`）；
  `agentx_knowledge_chunk_pgvector` 只在 `agentx.knowledge.index.mode=pgvector` 时存在，
  由同一 `agentx_*` 发现查询动态纳入并核对行数，`jdbc` 模式下不视为缺失。
- `verify-all.ps1` 的 Full 已透传 `-UseDockerFirefox`/`-FirefoxImage`；`verify-all.tests.ps1`
  覆盖 Docker Firefox 接线与报告 `environment.browsers.firefoxDocker=true`。

## v0.302 验收状态（2026-12-29）

| 验收项 | 状态 | 证据 |
|---|---|---|
| 多阶段镜像与非 root 运行 | 通过 | `docker build` 成功；`scripts/verify-docker-compose.ps1` 19 项检查全绿（含缺密钥 fail-fast、镜像仅运行时产物、双实例非 root/健康检查、同源控制台、经 Caddy 反代登录后 A/B 双实例会话共享、共享第 6 次 `429`、注销后双实例 `401`，`down -v` 清理）。 |
| 全表备份恢复演练 | 通过 | `scripts/verify-postgres-backup-restore.ps1`：从 `pg_tables` 动态发现 28 张 `agentx_*` 表，核对 V1–V22 必需清单、schema 版本与每表行数；`schema version after restore=22`。 |
| V21 跨实例登录限流 | 通过 | `JdbcConsoleLoginRateLimiterTest`（H2 + SQLite）、`SchemaMigrationTest` V20→V21、`PostgresJdbcAcceptanceTest` 双实例共享桶断言；`verify-docker-compose.ps1` 经反代第 6 次登录失败返回 `429`。 |
| OIDC/SSO | 通过（回环 IdP） | `OidcConsoleAuthTest` 11 项：RS256/ES256、PKCE S256、错误签名/过期/iss/aud/nonce/state、重放拒绝、无权限角色 403、注销失效、管理员/审批人隔离、存储与响应无 token/secret；`LoginView.test.ts` 4 项。 |
| V22 投递健康与运维概览 | 通过 | `DeliveryStatusApiTest`：SIEM/告警成功/连续失败计数累加与清零、库与响应均无 URL/token/响应正文、概览按会话作用域并忽略 query 覆盖；`SchemaMigrationTest` V21→V22；`OperationsView.test.ts`、`KnowledgeBaseDetailView.test.ts` 新用例覆盖概览/401/409 保留输入。 |
| 严格 CSP/sandbox 与可访问性 | 通过（Firefox 显式 blocked） | `embed-sdk` 41 项单测（含严格 CSP 策略、Marionette 客户端、键盘/焦点/Escape/IME/ARIA）与 `npm run typecheck` 通过；真实浏览器矩阵 Edge/Chrome 均 `passed`（每浏览器运行 `baseline,strict-csp`，响应头无 `unsafe-inline`/`unsafe-eval`，宿主与 iframe `securitypolicyviolation` 均为 0；输出 `axTreeSemantics=true`/`a11ySemantics=true`）；本机未安装 Firefox，矩阵显式输出 `blocked` 与安装/`-FirefoxPath` 提示，`target/browser-acceptance-matrix-summary.json` 留档。 |
| 双实例 + PG 16 + 10k 分块压测 | 通过 | `scripts/verify-load-benchmark.ps1`（`agentx-server-0.302.0-SNAPSHOT.jar`）：硬门禁 errorRate **0 (0/180)**、duplicateExecutions **0**、unauthorizedHits **0**；Run 并发 48/48 成功、双 Worker 观测 2 个租约持有者且 0 重复执行；SSE 首事件 p50/p95/p99 **48/53/53 ms**、终态 **55/100/100 ms**、事件表轮询基线 **126.55 QPS**；审批并发 36×200 + 12×409、写台账 0 行且 `UNIQUE(approval_id)` 存在；7 文档 11,200 子块（14,000 总分块）混合检索 p50/p95/p99 **796/1365/1453 ms**、JVM 峰值堆 254.6 MB；报告 `target/verification/20261229T110229Z-ac82daf9/benchmark.md` 与 `benchmark.json`。已确认 `maxCandidates=5000` 仅覆盖 11,200 子块的 44.6%，作为后续 `pgvector`/`tsvector` 评估依据。 |
| `verify-all.ps1 -Profile Full` | 通过 | `0a80119` 上 `scripts/verify-all.ps1 -Profile Full` **14/14 步骤通过（exit 0，`workspaceDirty=false`）**：报告 `target/verification/20261229-110830-301adac1/summary.md`；Maven 500 项（PG 实库全量 500/500，含 `PgNotifyEventWakeupTest`/`PostgresRunEventNotifierTest`）、控制台 Vitest 47/47、`embed-sdk` 41/41、PG 16 实库、28 张表备份恢复、MCP SDK、管理观测、含严格 CSP 的浏览器矩阵、控制台 E2E 全部通过。`verify-all.tests.ps1` 4 项自测通过（含 `backup-restore` 与 `-FirefoxPath` 接线）。 |

> 下表保留 v0.298 时代的历史验收记录与真实在线环境阻塞说明；其中“无 OIDC/严格 CSP/跨浏览器矩阵”等表述仅描述当时版本。

## 当前状态

| 验收项 | 状态 | 证据/阻塞 |
|---|---|---|
| 全量本地测试 | 通过 | `mvn test`：326 run / 322 pass / 0 fail / 0 error / 4 skipped；4 skipped 是 PostgreSQL 实库类 |
| 浏览器嵌入 SDK（Node） | 通过 | `node embed-sdk/test/agentx-embed.test.mjs`：5 tests，0 fail（含审批辅助方法/待办响应头/批量体）；无可计 Maven 测试数，无运行时第三方依赖 |
| 嵌入 token 角色目录（v0.58） | 通过（2026-12-25） | `RoleCatalogTest`（2：空目录兼容、受限目录/非法配置）；`EmbedTokenRoleCatalogControllerTest`（1：目录外签发 400、允许角色成功、admin-key `GET /v1/admin/roles`）；无数据库迁移 |
| 嵌入 Web Component（jsdom） | 通过（2026-12-25） | `node embed-sdk/test/agentx-chat.test.mjs`：3 tests，0 fail；shadow DOM 流式气泡/公共事件、429 安全错误、主题变量/观察属性；不是浏览器 UI 验收 |
| 真实无头浏览器嵌入 smoke（v0.62） | 通过（2026-12-25） | `scripts/verify-browser-embed-acceptance.ps1`（Edge 159 headless + CDP）：SDK run `run_389b08a0fca849a7bdbaa355a12437fb`（SSE events 4 counts，lastSequence=7，reply=AgentX echo: hello browser sdk）；`<agentx-chat theme="dark">` run `run_d4dc5d8651044ab6abf30d90247a3237`，双气泡、`agentx-run-complete`、computed bg `#111827`；临时 profile/server 已清理；非跨浏览器矩阵/可访问性/iframe 沙箱验收 |
| 真实浏览器 iframe 嵌入 smoke（v0.63） | 通过（2026-12-25） | 同一无头 Edge 验收加载 `agentx-frame.html` iframe：fragment 被清空、title=`Iframe acceptance`、iframe 内聊天 run `run_52198b7810714ee5b2c0ce81c27b774c` 成功并显示 echo reply；本次 SDK `run_15acc7def703447a9fb878ca194b54bd`、chat `run_e2b19a5323c5429db7bef4fd24995996`；未设置 sandbox，不是严格沙箱/CSP 验收 |
| iframe 嵌入页配置（Node） | 通过（2026-12-25） | `node embed-sdk/test/iframe-config.test.mjs`：2 tests，0 fail；fragment base-url/token 解析、URL 规范化、缺失/不安全输入/超长 token 拒绝且错误不回显 token；不是浏览器沙箱/CORS UI 验收 |
| SIEM 自动调度与持久游标（H2，v0.53） | 通过（2026-12-25） | `AuditSiemSchedulerTest`（2）、`JdbcAuditSiemCursorStoreTest`（2）、`AuditSiemPropertiesTest`（3）、`SchemaMigrationTest`（10，含 V8→V9）；真实 loopback webhook，模拟/真实 JDBC 游标租约与升序查询；未做多实例真实 PostgreSQL 调度 soak |
| Prometheus 指标抓取（v0.54） | 通过（2026-12-25） | `RuntimeMetricsPrometheusTest`（1：文本格式/排序/label 转义）、`AdminMetricsControllerTest`（2：快照/HTTP 风格响应与 Prometheus 鉴权/内容类型）；只验证同一 H2 快照的渲染，不是外部 Prometheus server 抓取验收 |
| 多人审批门槛（H2，v0.55） | 通过（2026-12-25） | `ToolApprovalServiceTest` 新增 quorum 用例（2 个不同审批人、重复票幂等、门槛后 APPROVED；H2 JDBC 投票表）；`SchemaMigrationTest` 新增 V9→V10；未做真实外部审批人多实例/浏览器 UI 验收 |
| 审批决定理由（H2，v0.60） | 通过（2026-12-25） | `ToolApprovalServiceTest` 8 个（含理由 trim/500 字符/单审批与 quorum 存库）；`SchemaMigrationTest` 14 个（含 V11→V12）；未做真实浏览器审批 UI |
| 审批投票历史查询（v0.64） | 通过（2026-12-26） | `ToolApprovalServiceTest.quorumNeedsDistinctApprovers...` 验证 owner 可读 2 票、`first review`/`second review` reason、排序与越权 404；PostgreSQL 16 实库见下 |
| SIEM 游标状态/手动重放（v0.65） | 通过（2026-12-26） | `JdbcAuditSiemCursorStoreTest` 扩展状态/活跃租约拒绝重置/过期后清空；`AuditSiemAdminControllerTest` 验证 admin-only、状态字段、409 与 reset；PostgreSQL 16 实库见下 |
| 指标阈值告警评估（v0.66） | 通过（2026-12-26） | `RuntimeAlertEvaluatorTest`：超阈规则触发、等于不触发、admin-only、负数启动失败；`GET /v1/admin/metrics/alerts` 仅拉取式聚合评估 |
| 手动告警 webhook 投递（v0.67） | 通过（2026-12-26） | `AlertWebhookDeliveryServiceTest`：本地 HTTP 接收端收到 POST/Bearer/JSON、无告警不发请求、503 固定 500 不泄露上游 body、配置校验；仅手动同步投递 |
| admin key 轮换验证（v0.68） | 通过（2026-12-26） | `AdminKeyVerifierTest`：active/旧验证 key 均接受、移除旧 key 后立即 401、未知 key 固定 401、过短/重复配置启动失败；无 KMS/热更新 |
| 定时告警 webhook 调度（v0.69） | 通过（2026-12-26） | `AlertWebhookDeliveryServiceTest` 扩展 tick 吞掉失败、下一 tick 重试成功、非法间隔拒绝；可选单线程调度，无去重/历史 |
| 模型成本汇总查询（v0.70） | 通过（2026-12-26） | `JdbcModelCostSummaryStoreTest` H2 窗口/分组聚合；`ModelCostReportingServiceTest` admin-only 与 31 天/ISO/反向/缺失校验；读取既有 `model.cost` 事件 |
| 供应商结算 CSV 对账脚本（v0.71） | 通过（2026-12-26） | `scripts/reconcile-model-costs.ps1` 用合成 summary/CSV 验证匹配（2 OK、exit 0）与差异（m1 DIFF -0.01、exit 1）；不输出 admin key；只读辅助脚本，不计入 Maven |
| 连接器角色目录校验（v0.72） | 通过（2026-12-26） | `ConnectorRoleCatalogValidatorTest`：受限目录接受 HTTP allowed-role，HTTP/MCP 目录外角色启动失败，空目录不限制；不改变运行时授权 |
| 会话列表分页（v0.73） | 通过（2026-12-26） | `SessionServiceTest` 两页 keyset/owner scope/非法 limit+cursor；`JdbcSessionRepositoryListTest` H2 DESC/ownership；`CorsApiTest` 校验 Session 游标 exposed 头 |
| 嵌入 SDK 会话列表（v0.74） | 通过（2026-12-26） | `agentx-embed.test.mjs` 新增 listSessions 测试：可选 query 编码、bearer、`nextCursor` 从响应头解包；Node 总 11（SDK 6/chat 3/iframe 2），Maven 不变 |
| Web Component 会话续接（v0.75） | 通过（2026-12-26） | `agentx-chat.test.mjs` 新增 session-id 用例：trim 后直接 startRun、不创建 session、started 事件 sessionId 正确、newSession 清属性；Node 总 12 |
| 浏览器验收覆盖会话列表（v0.76） | 通过（2026-12-26） | 无头 Edge + CDP 真实浏览器 `listSessions({limit:50})` 包含创建会话，输出 `sessionsListed=true`；run `run_1fd3a5...fd750` / `run_e8efc1...9e1e` / `run_e87d9d...ce297` |
| 访问策略角色目录校验（v0.77） | 通过（2026-12-26） | `ConnectorRoleCatalogValidatorTest` 扩展：access-policy 规则 roles=`approver` 通过、`ghost-role` 启动失败；目录空仍不限制 |
| Web Component 基础可访问性语义（v0.78） | 通过（2026-12-26，jsdom） | `agentx-chat.test.mjs` 第 5 用例：region/aria-labelledby/title、log/live/relevant、status、actions/input label、focus-visible、send 期间 aria-busy true→false；非完整可访问性验收 |
| 浏览器验收基础可访问性语义（v0.79） | 通过（2026-12-26） | 无头 Edge 检查 chat region/title、log/live/relevant、status、textarea/actions label、发送期 aria-busy true→false，输出 `a11ySemantics=true`；`sessionsListed=true`；run `run_4a4f08...6dbb` / `run_2b731a...916c` / `run_323b27...19fe` |
| 会话运行列表分页（v0.80） | 通过（2026-12-26） | `RunServiceTest` keyset/owner/非法 limit+cursor；`JdbcRunStoreListBySessionTest` H2 DESC/keyset/session 隔离；`CorsApiTest` Run 游标 exposed 头 |
| 嵌入 SDK 运行列表（v0.81） | 通过（2026-12-26） | `agentx-embed.test.mjs` 新增 listRuns：GET `/v1/sessions/sess_1/runs`、`?limit=25` / `?limit=1&cursor=next%2Fwith+space`、Bearer、Run header 解包；Node 总 14 |
| 浏览器验收覆盖运行列表（v0.82） | 通过（2026-12-26） | 无头 Edge 在 listSessions 后调用 `listRuns(session.sessionId,{limit:50})`，断言含 created runId，输出 `runsListed=true`；SDK `run_680704...9b36`、chat `run_809e73...24f5`、iframe `run_e203c7...b57c` |
| 嵌入 SDK 审批投票历史（v0.83） | 通过（2026-12-26） | `agentx-embed.test.mjs` 审批辅助用例增加 `listApprovalVotes(run_1,apr_1)`：GET `/v1/runs/run_1/approvals/apr_1/votes`、Bearer、`approverExternalUserId/decidedAt/reason`；Node 总 14 |
| 嵌入 SDK 当前配额查询（v0.84） | 通过（2026-12-26） | `agentx-embed.test.mjs` 新增 getCurrentLimits：GET `/v1/limits/current`、Bearer、runStarts/tokens/cost 限额-已用-窗口-币种；Node 总 15（SDK8/chat5/iframe2） |
| 嵌入 SDK 用户 OAuth 连接辅助（v0.85） | 通过（2026-12-26） | `agentx-embed.test.mjs` 新用例：list/start/complete/revoke 四个公开 user-connection 路由、Bearer、complete `{state,code}` body、连接/授权响应字段；Node 总 16 |
| 嵌入 SDK 审计查询辅助（v0.86） | 通过（2026-12-26） | `agentx-embed.test.mjs` 新用例：审计过滤 query、GET `/v1/audit/tool-calls`、`X-AgentX-Audit-Next-Cursor` 解包、Bearer；summary query/计数/tools；Node 总 17 |
| MCP 工具目录显式刷新（v0.87） | 通过（2026-12-26） | `McpConnectorTest` 刷新后 provider 见新描述、失败保留旧快照；`McpConnectorAdminControllerTest` 401/404；Maven 326 run / 322 pass，PG 326/326 |
| MCP 工具目录定时刷新（v0.88） | 通过（2026-12-26） | `McpConnectorTest.schedulerTickRefreshesCatalogAndIntervalIsBounded` tick 后 provider 见 Scheduled、interval<1000 拒绝、close 幂等；Maven 326 run / 322 pass，PG 326/326 |
| 嵌入 SDK 审计导出辅助（v0.89） | 通过（2026-12-26） | `agentx-embed.test.mjs` 审计 helper 用例增加导出 mock：GET `/v1/audit/tool-calls/export`、query 编码、Bearer、CSV 文本、Content-Type 与 `export-next` cursor；Node 总 18 |
| MCP 刷新状态只读查询（v0.90） | 通过（2026-12-26） | `McpConnectorTest` 状态初始/成功/失败断言；`McpConnectorAdminControllerTest` status 401/404；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| 配额配置只读查询（v0.91） | 通过（2026-12-26） | `AdminLimitsControllerTest`：admin-only 401；base 窗口/限额/币种与 override 字段、null 继承；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| 聊天组件键盘取消（v0.92） | 通过（2026-12-26） | `agentx-chat.test.mjs` 新增 aria-keyshortcuts 与发送中 Escape 取消断言，取消 runId/状态文案；Node 总 19（SDK10/chat6/iframe2） |
| MCP 工具目录只读查询（v0.93） | 通过（2026-12-26） | `McpConnectorTest` catalog 初始/失败保留断言；`McpConnectorAdminControllerTest` tools 401/404；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| 嵌入签名密钥环只读查询（v0.94） | 通过（2026-12-26） | `EmbedSigningKeysControllerTest` active/verification key id 只读返回与 401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| 嵌入 SDK SIEM 审计投递辅助（v0.95） | 通过（2026-12-26） | `agentx-embed.test.mjs` 审计 helper mock 增加 POST `/v1/audit/tool-calls/deliver`：query 过滤、Bearer、`{delivered:true,rows:2}`、`deliver-next` cursor；Node 总 19 |
| admin key 验证环计数查询（v0.96） | 通过（2026-12-26） | `AdminKeyRingControllerTest` 使用 active+2 旧测试 key 返回 3/2 计数与 401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| SIEM 调度运行态只读查询（v0.97） | 通过（2026-12-26） | `AuditSiemSchedulerTest` 成功/失败/租约跳过状态断言；`AuditSiemRuntimeControllerTest` 401 与 disabled 空视图；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| Edge/Chrome 双浏览器 smoke（v0.98） | 通过（2026-12-26） | 同一 0.97.0 服务构建分别用真实无头 Edge（`run_3a3723...e12b`）与 Chrome（`run_0934c8...6d3f`）；两者 `BROWSER SDK ACCEPTANCE PASSED`，`lastSequence=7`/`sessionsListed=true`/`runsListed=true`/`a11ySemantics=true` |
| 双浏览器验收包装脚本（v0.99） | 通过（2026-12-26） | `verify-browser-embed-acceptance-matrix.ps1` 顺序跑 Edge/Chrome；两次 `BROWSER MATRIX OK`，最终 `BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome`；Edge `run_554f...9b52`、Chrome `run_ad68...98daf` |
| 告警 webhook 调度运行态只读查询（v0.100） | 通过（2026-12-26） | `AlertWebhookDeliveryServiceTest` 失败/成功 runtime 断言；`AlertWebhookRuntimeControllerTest` 401 与 disabled 空视图；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| 告警配置只读查询（v0.101） | 通过（2026-12-26） | `AlertConfigurationControllerTest` 阈值 null/数值、webhook 布尔/超时/调度字段与 401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| MCP 刷新调度配置只读查询（v0.102） | 通过（2026-12-26） | `McpScheduleControllerTest` 显式 true/true/30000、缺省 false/false/60000、schedulerPresent=false 与 401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| iframe session-id 续接（v0.103） | 通过（2026-12-26） | `iframe-config.test.mjs` 3 个；真实 Edge/Chrome iframe smoke 均校验组件 session-id 与 `frameRun.sessionId` 复用 SDK 会话；Node 总 20 |
| iframe theme 透传（v0.104） | 通过（2026-12-26） | `iframe-config.test.mjs` 4 个；真实 Edge/Chrome iframe smoke 校验 theme=dark 与 computed `--agentx-chat-bg=#111827`；Node 总 21 |
| OAuth 配置只读目录（v0.105） | 通过（2026-12-26） | `OAuthConfigurationControllerTest` 共享 client/用户 provider 安全字段、关闭空列表与 401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| 真实浏览器 Accessibility 树 smoke（v0.106） | 通过（2026-12-26） | CDP `Accessibility.getFullAXTree` 在 Edge/Chrome 均验证 region/log/status/textbox/Send/New 与 `axTreeSemantics=true` |
| OAuth token 缓存状态只读查询（v0.107） | 通过（2026-12-26） | `OAuthTokenServiceTest` cached/expiry/revoke=false；`OAuthTokenCacheControllerTest` 禁用空/未缓存/401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| admin 数据库健康检查（v0.108） | 通过（2026-12-26） | `AdminDatabaseHealthControllerTest` H2 200、down DataSource 503、401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| HTTP 连接器工具目录只读查询（v0.109） | 通过（2026-12-26） | `HttpConnectorCatalogControllerTest` 四类工具/OpenAPI allowlist、禁用空与 401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| SIEM 调度配置只读查询（v0.110） | 通过（2026-12-26） | `AuditSiemRuntimeControllerTest` 显式 interval/maxRows/timeout、默认值/401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| OAuth 用户连接聚合摘要（v0.111） | 通过（2026-12-26） | `JdbcOAuthUserConnectionSummaryTest` billing1/crm2 聚合排序；`OAuthUserConnectionSummaryControllerTest` 映射/禁用/401；Maven 326 run / 322 pass，PG 326/326（端口 55482） |
| iframe 高度通知（v0.112） | 通过（2026-12-26） | 真实 Edge/Chrome iframe smoke 收到 source/origin/type 校验通过的 resize 正高度；均 `resizeReported=true` |
| iframe host helper（v0.113） | 通过（2026-12-26） | `iframe-host.test.mjs` 2 个 jsdom 测试：fragment/resize/cleanup 与无效配置不设 src；Node 总 23 |
| iframe host helper 浏览器验收（v0.114） | 通过（2026-12-26） | 真实 Edge/Chrome 改用 `attachAgentXFrame`；均 `resizeReported=true`、`hostHelperResize=true`、foreign-origin 消息被忽略 |
| iframe host helper 跨源 origin（v0.115） | 通过（2026-12-26） | `iframe-host.test.mjs` 显式 `frameOrigin` 正/误 origin 校验；Node 仍 23 |
| iframe TypeScript 类型声明（v0.116） | 通过（2026-12-26） | `.d.mts` 声明；临时 tsc 5.9.3 strict/NodeNext 校验退出 0；Node/Maven 计数不变 |
| embed SDK NodeNext 类型声明兼容（v0.117） | 通过（2026-12-26） | `agentx-embed.d.ts`→`agentx-embed.d.mts`；tsc strict NodeNext 导入构造退出 0 |
| `<agentx-chat>` 类型声明（v0.118） | 通过（2026-12-26） | `agentx-chat.d.mts`；tsc strict NodeNext 创建组件/调用方法校验退出 0 |
| `<agentx-chat>` 类型化事件（v0.119） | 通过（2026-12-26） | `AgentXChatEventMap` 与 add/removeEventListener 重载；tsc strict NodeNext detail 类型校验退出 0 |
| 当前边界文档校正（v0.120） | 完成（2026-12-26） | README 过时边界同步；`git diff --check`；无代码/测试/API/DB 变更 |
| 管理员应用信息（v0.121） | 通过（2026-12-26） | `AdminApplicationInfoControllerTest`：版本/JVM/startedAt/uptime/checkedAt 与 401；Maven 326/322，PG 326/326（端口 55495） |
| admin 全局工具调用审计聚合（v0.122） | 通过（2026-12-26） | `AdminAuditSummaryControllerTest` 映射/过滤透传/缺时间窗 400/401；`JdbcPersistenceTest` 跨 tenant 全局聚合；Maven 326/322，PG 326/326（端口 55495） |
| Prometheus 应用版本信息（v0.123） | 通过（2026-12-26） | `RuntimeMetricsPrometheusTest` 断言 `agentx_app_info{version=...} 1`；复用 manifest version；Maven 326/322，PG 326/326（端口 55495） |
| admin 聚合健康（v0.124） | 通过（2026-12-26） | `AdminHealthControllerTest` H2 200、down DataSource 503、version/checkedAt、401；Maven 326/322，PG 326/326（端口 55495） |
| Prometheus 版本指标接线测试（v0.125） | 通过（2026-12-26） | `AdminMetricsControllerTest` scrape 断言 `agentx_app_info{version=<ApplicationBuildInfo.version()>} 1`；无生产代码变化 |
| `<agentx-chat>` 输入法组合态 Enter 保护（v0.126） | 通过（2026-12-26） | `agentx-chat.test.mjs` 第 7 个测试：isComposing Enter 不发送/不 preventDefault，普通 Enter 仍发送；Node 总 23 |
| Prometheus 应用启动时间/uptime（v0.127） | 通过（2026-12-26） | `AdminMetricsControllerTest` 断言 startedAt=NOW-90s、uptime=90 与 start timestamp；Maven 326/322，PG 326/326（端口 55495） |
| `<agentx-chat>` 错误气泡 role=alert（v0.128） | 通过（2026-12-26） | `agentx-chat.test.mjs` 429 安全错误测试断言 `.bubble.error` 的 role=alert；Node 仍 23 |
| admin 观测验收脚本（v0.129） | 通过（2026-12-26） | 真实 0.128 JAR + 临时 SQLite：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`，version=0.128.0-SNAPSHOT、databaseReachable=True、prometheusAppInfo=true、prometheusUptimeSeconds=1 |
| iframe host helper 高度上限（v0.130） | 通过（2026-12-26） | `iframe-host.test.mjs`：maxHeight=400 将 999 夹为 400，maxHeight=0 不设 src；Node 仍 23 |
| `<agentx-chat>` 流式自动滚动（v0.131） | 通过（2026-12-26） | `agentx-chat.test.mjs` 首测用可控 scrollHeight/scrollTop，每个 agentx-event 重置 scrollTop=0 后最终断言 500；Node 仍 23 |
| admin 全局工具调用审计列表（v0.132） | 通过（2026-12-26） | `JdbcPersistenceTest` 跨 tenant 8 行/limit=3→5 行 keyset；`AdminAuditSummaryControllerTest` list 字段/limit+1/Next-Cursor/limit=0 400；Maven 326/322，PG 326/326（端口 55495） |
| admin 全局工具调用审计导出（v0.133） | 通过（2026-12-26） | `AdminAuditSummaryControllerTest` CSV 附件/no-store/nosniff/Next-Cursor 与 maxRows=2 取前 2 行；Maven 326/322，PG 326/326（端口 55495） |
| 拥有者会话重命名（v0.134） | 通过（2026-12-27） | `SessionServiceTest` trim/空白/超长/他人 404/updatedAt+列表重排；`JdbcSessionRepositoryListTest` 更新/回读/缺失抛错；`PlatformApiTest` HTTP 200/空白 400/Bob 404；Maven 326/322，PG 326/326（端口 55495） |
| 嵌入 SDK `renameSession`（v0.135） | 通过（2026-12-27） | SDK 首测断言 POST `/v1/sessions/sess_1/rename`、bearer、JSON `{title}` 原样转发与 SessionView 返回；全部 Node 23（SDK10/chat7/config4/host2）；tsc strict check exit 0 |
| `<agentx-chat>.renameSession`（v0.136） | 通过（2026-12-27） | chat 首测验证无会话 reject 与有会话 POST `/v1/sessions/sess_chat/rename`/Bearer/body 原样/返回 SessionView；Node 仍 23，tsc strict exit 0 |
| 真实浏览器会话重命名 smoke（v0.137） | 通过（2026-12-27） | 0.136 JAR 实际 headless Edge/Chrome：`BROWSER SDK ACCEPTANCE PASSED`，sdkRenamed=true、chatRenamed=true、a11ySemantics=true、hostHelperResize=true、theme=#111827；见 section 93 |
| Prometheus JVM heap 指标（v0.138） | 通过（2026-12-27） | `AdminMetricsControllerTest` 正则断言 `agentx_jvm_heap_used_bytes` 非负整数与 `agentx_jvm_heap_max_bytes` >0；Maven 326/322，PG 326/326（端口 55495） |
| admin 观测脚本补 heap/响应头验收（v0.139） | 通过（2026-12-27） | 0.138 JAR 实跑 `ADMIN OBSERVABILITY ACCEPTANCE PASSED`，新增 prometheusJvmHeap=true / prometheusCacheControl=no-store；验证 Content-Type text/plain、no-store、heap used≥0/max>0 |
| Prometheus JVM 线程/类加载指标（v0.140） | 通过（2026-12-27） | `AdminMetricsControllerTest` 正则断言 threads live/peak 与 classes loaded 为正整数；Maven 326/322，PG 326/326（端口 55495） |
| admin 观测脚本补线程/类加载验收（v0.141） | 通过（2026-12-27） | 0.140 JAR 实跑 `ADMIN OBSERVABILITY ACCEPTANCE PASSED`，新增 prometheusJvmThreads=true / prometheusJvmClasses=true；三个 gauge 均为正整数 |
| admin 观测脚本补全局审计端点验收（v0.142） | 通过（2026-12-27） | 0.141 JAR 实跑：adminAuditListed=true / adminAuditSummarized=true / adminAuditExported=true；空列表 `[]`、summary totalEvents=0、export 返回安全 CSV 头 |
| 真实浏览器 IME Enter 验收（v0.143） | 通过（2026-12-27） | 0.142 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 imeEnterGuarded=true；isComposing Enter 不 preventDefault/不发送/保留输入/aria-busy=false |
| Prometheus JVM GC 指标（v0.144） | 通过（2026-12-27） | `AdminMetricsControllerTest` 正则断言 collections_total 非负整数与 seconds_total 3位小数 counter；Maven 326/322，PG 326/326（端口 55495） |
| admin 全局审计时间线（v0.145） | 通过（2026-12-27） | `AdminAuditSummaryControllerTest` stub 3 行事件聚合为单小时桶（total/started/completed/failed=3/1/1/1），非法 `bucket=minute` 400；Maven 326/322，PG 326/326（端口 55495） |
| 审计时间线多桶分页测试（v0.146） | 通过（2026-12-27） | `ToolCallAuditServiceTest` 的 500+1 事件跨 08/09 两小时桶，timelineAll 续读共 4 次 store reads、桶计数 500/1；非法 bucket 不再读 store；Maven 326/322，PG 326/326（v0.145 生产代码） |
| admin 观测脚本补时间线验收（v0.147） | 通过（2026-12-27） | 0.146 JAR 实跑：`adminAuditTimeline=true`；timeline?bucket=hour 返回 bucket=hour、from/to 非空、空 buckets=[] |
| 会话 run 列表 status 过滤（v0.148） | 通过（2026-12-27） | `RunServiceTest` failed/SUCCEEDED 与非法 status；`JdbcRunStoreListBySessionTest` 内存/JDBC 状态过滤；SDK listRuns query=status；Maven 326/322，PG 326/326（端口 55495），Node 23 |
| 真实浏览器 run status 过滤验收（v0.149） | 通过（2026-12-27） | 0.148 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `runsStatusFiltered=true`；succeeded 只含本次 run，failed 空 |
| run status 过滤分页测试（v0.150） | 通过（2026-12-27） | 服务/JDBC 测试在 succeeded 序列追加 run_e 并以 limit=1 验证首尾页 run_e→run_b 与 cursor；Maven 326/322，PG 326/326（v0.148 生产代码，端口 55495），Node 23 |
| admin 观测脚本补 GC 指标验收（v0.151） | 通过（2026-12-27） | 0.150 JAR 实跑：`prometheusJvmGc=true`；GC collections 非负整数、seconds 三小数 counter 文本正则通过 |
| 审计时间线 day 桶测试（v0.152） | 通过（2026-12-27） | `ToolCallAuditServiceTest` 同一 500+1 数据 day 桶 reads 4→6、1 个日桶起点 2026-12-24T00:00:00Z、total/started/completed=501/500/1；Maven 326/322，PG 326/326（v0.148 生产代码） |
| PostgreSQL 备份恢复演练重验（v0.153） | 通过（2026-12-27） | 端口 55496 全量 326/326 → `pg_dump -Fc` → 新库 `pg_restore` → schema V12/13 表行数一致；`POSTGRES BACKUP/RESTORE DRILL PASSED` |
| 运行事件 after 增量查询（v0.154） | 通过（2026-12-27） | `GET /v1/runs/{id}/events?after=2` 公开增量过滤，负值 400/owner 404 沿用；SDK listEvents query 与无 query 路径验证；Maven 326/322，PG 326/326（端口 55497），Node 23 |
| 真实浏览器 events after 验收（v0.155） | 通过（2026-12-27） | 0.154 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `eventsAfterFiltered=true`；after=lastSequence-1 仅最终事件，after=lastSequence 为空 |
| admin 观测脚本补时间线非法桶验收（v0.156） | 通过（2026-12-27） | 0.155 JAR 实跑：`adminAuditTimelineInvalidRejected=true`；`timeline?bucket=minute` 返回 400 |
| 会话列表 title 子串过滤（v0.157） | 通过（2026-12-27） | 服务/内存/JDBC/SDK 可选 title 字面子串过滤，大小写不敏感、空白/超长 400、% 按字面；Maven 326/322，PG 326/326（端口 55498），Node 23 |
| 真实浏览器会话 title 过滤验收（v0.158） | 通过（2026-12-27） | 0.157 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `sessionsTitleFiltered=true`；不区分大小写匹配本次 session，无匹配 title 空数组 |
| JDBC 会话 title 过滤游标测试（v0.159） | 通过（2026-12-27） | `JdbcSessionRepositoryListTest` 验证 title=report 下 keyset 续页 sess_b→sess_a，以及 `%_!`/`%` 仅字面匹配 100%_! literal 而非 other bang!；Maven 326/322，PG 326/326（v0.157 生产代码） |
| 真实浏览器空白 title 过滤验收（v0.160） | 通过（2026-12-27） | 0.159 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `sessionsTitleInvalidRejected=true`；空白 title 返回 400 `invalid_request` |
| 审批列表 status 过滤（v0.161） | 通过（2026-12-27） | `ToolApprovalServiceTest` EXECUTED 后按 executed 过滤、PENDING 空、bogus 为 INVALID_REQUEST；SDK listApprovals status query；Maven 326/322，PG 326/326（端口 55499），Node 23 |
| 真实浏览器审批 status 过滤验收（v0.162） | 通过（2026-12-27） | 0.161 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `approvalStatusFiltered=true`；Echo run 无审批，空与 pending 均空，bogus 400 invalid_request |
| README 审计边界同步 admin 时间线（v0.163） | 文档同步 | 更新过时“无时间分桶”描述，列出 v0.132/v0.133 全局列表/导出、v0.122 全局聚合、v0.145 UTC hour/day 时间线；无生产/测试变更 |
| API 审计边界同步 admin 时间线（v0.164） | 文档同步 | 区分 scoped auditor 无时间分桶/后台导出任务与 admin-key-only 全局列表/导出/聚合/UTC hour-day 时间线；修正 API.md 另一处过时描述 |
| PostgreSQL 备份恢复演练再次重验（v0.165） | 通过（2026-12-27） | 端口 55500 全量 326/326 → `pg_dump -Fc` → 新库 `pg_restore` → schema V12/13 表行数一致；`POSTGRES BACKUP/RESTORE DRILL PASSED` |
| Node 第二宿主 SDK 验收重跑（v0.166） | 通过（2026-12-27） | 0.165 JAR + 临时 Echo/SQLite/loopback：`EMBED SDK NODE HOST ACCEPTANCE PASSED`，run=run_76bb4511601849b5aec76436302e07e0、lastSequence=7 |
| 审批列表 toolName 过滤（v0.167） | 通过（2026-12-28） | `ToolApprovalServiceTest` executed+create_refund trim 命中、create_note 空、blank/129 为 INVALID_REQUEST；SDK status+toolName query；Maven 326/322，PG 326/326（端口 55501），Node 23 |
| 真实浏览器审批 toolName 过滤验收（v0.168） | 通过（2026-12-28） | 0.167 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `approvalToolNameFiltered=true`；status+toolName 组合空结果，空白 toolName 400 invalid_request |
| 会话列表 updatedAfter 过滤（v0.169） | 通过（2026-12-28） | `SessionServiceTest`/`JdbcSessionRepositoryListTest` 验证严格 after 与 title 组合；`PlatformApiTest` 畸形 instant 400；SDK query encoding；Maven 326/322，PG 326/326（端口 55502），Node 23 |
| 真实浏览器会话 updatedAfter 过滤验收（v0.170） | 通过（2026-12-28） | 0.169 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `sessionsUpdatedAfterFiltered=true`；title+过去下界包含本次 session、未来下界空、非法 instant 400 |
| 会话运行列表 createdAfter 过滤（v0.171） | 通过（2026-12-28） | `RunServiceTest`/`JdbcRunStoreListBySessionTest` 验证 status+after 与严格边界；`PlatformApiTest` 畸形 instant 400；SDK query encoding；Maven 326/322，PG 326/326（端口 55503），Node 23 |
| 真实浏览器运行 createdAfter 过滤验收（v0.172） | 通过（2026-12-28） | 0.171 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `runsCreatedAfterFiltered=true`；status+过去下界包含本次 run、未来下界空、非法 instant 400 |
| 运行事件 type 过滤（v0.173） | 通过（2026-12-28） | `RunServiceTest` message.delta 过滤返回 3/4、未知型空、blank/65 invalid；`PlatformApiTest` after=2&type=message.delta 仅 delta 且空白 type 400；SDK query；Maven 326/322，PG 326/326（端口 55504），Node 23 |
| 真实浏览器事件 type 过滤验收（v0.174） | 通过（2026-12-28） | 0.173 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，新增 `eventsTypeFiltered=true`；delta 数一致、after+type 仅终态、未知型空、空白 type 400 |
| SSE 事件流 type 过滤（v0.175） | 通过（2026-12-28） | `PlatformApiTest` SSE `type=message.delta` 全为 delta、空白 type 400；SDK streamRun query；Maven 326/322（v0175b；首次 v0175 为 Windows 临时 SQLite 删除占用上下文关闭错误，重跑通过），PG 326/326（端口 55505），Node 23 |
| SSE 错误 JSON 协商修复与浏览器验收（v0.176） | 通过（2026-12-28） | 浏览器带 `Accept: text/event-stream` 空白 SSE type 曾返回 500；固定 ErrorView `application/json` 后 400；`PlatformApiTest` 加 Accept 断言 400/`invalid_request`；真实浏览器 `streamEventsTypeFiltered=true`；Maven 326/322，Node 23；PG 未重跑（Docker engine 不可用），最后 326/326 为 v0.175 |
| Web Component sendMessage 返回最终 RunView（v0.177） | 通过（2026-12-28） | chat 单测断言 `sendMessage('hello')` resolve 值与 `agentx-run-complete` 详情一致；真实浏览器新增 `chatSendReturnedRun=true`；Node 23/tsc 0，无 Java 改动 |
| 浏览器 SSE 未知 type 与 401 错误协商验收（v0.178） | 通过（2026-12-28） | 真实浏览器新增 `streamEventsTypeUnknownClosed=true`（未知 type 无 data 并正常结束）、`sseErrorNegotiation=true`（无效 token SSE Accept 得 401 `unauthenticated` JSON）；脚本 exit 0；仅验收无生产改动 |
| Web Component cancel 返回服务端 RunView（v0.179） | 通过（2026-12-28） | chat Escape 取消测试 mock cancelRun 返回 `cancelled` RunView，断言 Escape 调用一次、`await cancel()` 返回同一 RunView且再次调用；Node 23/tsc 0；无 Java 改动 |
| Web Component sessionId/runId 只读 getter（v0.180） | 通过（2026-12-28） | chat resume 测试断言 getter 为 sess_resume/run.runId且newSession后null；真实浏览器 `chatIdentityGetters=true`（getter与chatRun一致）；Node 23/tsc 0；无 Java 改动 |
| Node 第二宿主 SDK 验收再跑（v0.181） | 通过（2026-12-28） | 0.175 JAR（含 v0.176 修复）重跑脚本：`EMBED SDK NODE HOST ACCEPTANCE PASSED`，run=run_45cf977d70e9432cb4bcc602a50d74d2、lastSequence=7；仅验收，无生产/测试改动 |
| 当前树 Maven/Node 基线重验（v0.182） | 通过（2026-12-28） | 重跑默认 Maven **326 run / 322 pass / 4 skipped**（`maven-test-v0182.log`）与 Node **23/23**（`node-v0182-*.log`）；无生产/测试改动；PG 因 Docker 不可用未重跑，最后 326/326 为 v0.175 |
| 运行事件列表 limit 上限（v0.183） | 通过（2026-12-28） | `RunServiceTest` type+limit 首条及 0/501 invalid；`PlatformApiTest` after=2&type=message.delta&limit=1 仅 seq3（不含4）、limit=0 为400；SDK query；Maven 326/322，Node 23；Docker engine 仍不可用，PG 未重跑（最后 326/326 为 v0.175） |
| 真实浏览器事件 limit 续页验收（v0.184） | 通过（2026-12-28） | 0.183 JAR 实跑 exit 0：type+limit=1 返回一条 delta，以其 sequence 作 after 续取 counts-1 条且 sequence 更大，limit=0 得 400 `invalid_request`；新增 `eventsLimitFiltered=true`；仅验收无生产改动 |
| Web Component null 返回契约测试（v0.185） | 通过（2026-12-28） | chat 429 测试直接 `sendMessage` 与 error 事件并行，断言 error 详情且结果为 `null`；`_sending=false` 时 `cancel()` 返回 `null`；Node 23/tsc 0；仅测试无生产改动 |
| run 审批列表 limit 上限（v0.186） | 通过（2026-12-28） | `ToolApprovalApiTest` 两审批后 `?limit=1` 仅 apr_api_1、不含 apr_api_2，0/201 为 400；SDK query `?status=pending&toolName=create_refund&limit=1`；Maven 326/322，Node 23；PG 因 Docker 不可用未重跑 |
| 真实浏览器审批列表 limit 验收（v0.187） | 通过（2026-12-28） | 0.186 JAR 实跑 exit 0：Echo run `listApprovals({limit:1})` 为空数组、`limit=0` 400 `invalid_request`；新增 `approvalLimitFiltered=true`；截断由 v0.186 Maven 测试覆盖；仅验收无生产改动 |
| Web Component sendMessage 可选幂等键（v0.188） | 通过（2026-12-28） | chat 首测试传 `{idempotencyKey:'chat-idem-1'}`，断言 `/v1/sessions/sess_chat/runs` 请求头 `Idempotency-Key` 为该值；Node 23/tsc 0；无 Java 改动 |
| 真实浏览器聊天幂等键重放验收（v0.189） | 通过（2026-12-28） | 0.188 JAR 实跑 exit 0：浏览器用固定键 `browser-chat-idempotency-v0189` 发送聊天，再以同 session/message/key 重放 `startRun` 返回同一 runId；新增 `chatIdempotencyReplayed=true`；仅验收无服务端改动 |
| 审批投票历史 limit 上限（v0.190） | 通过（2026-12-28） | `ToolApprovalServiceTest` quorum 两条票后 `votes(...,1)` 仅首票 alice、0/201 为 INVALID_REQUEST；SDK `listApprovalVotes(...,{limit:1})` query `?limit=1`；Maven 326/322，Node 23；Docker 仍不可用 PG 未重跑 |
| PostgreSQL 16 实库验收恢复（v0.191） | 通过（2026-12-28） | 恢复 WSL `LxssManager` 后启动 Docker Desktop（Server 29.6.1），当前 v0.190 树 `verify-postgres.ps1 -HostPort 55508`：全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，一次性容器已清理，日志 `target/postgres-acceptance-v0191.log`；无代码改动 |
| PostgreSQL 备份/恢复演练重验（v0.192） | 通过（2026-12-28） | 当前树一次性 PostgreSQL 16（端口 55509）先跑全量 **326/326**，再 `pg_dump -Fc` → `agentx_restore` → `pg_restore`；恢复 schema V12、13 表行数一致（history=12），`POSTGRES BACKUP/RESTORE DRILL PASSED`，容器清理，日志 `target/postgres-backup-restore-v0192.log` |
| Node 第二宿主 SDK limit 查询验收（v0.193） | 通过（2026-12-28） | 0.192 JAR 实跑 `EMBED SDK NODE HOST ACCEPTANCE PASSED`：`listEvents({limit:1})` 返回1条、`listApprovals({limit:1})` 仍空数组，输出 `listLimits=true`；run=run_ef4f11ee25fb4a928736c6ba8fbd20fe、lastSequence=7；仅验收无 Java 改动 |
| 审批投票 limit 变更后的浏览器回归验收（v0.194） | 通过（2026-12-28） | 0.192 JAR 重跑真实无头浏览器 smoke exit 0：`chatIdempotencyReplayed=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`lastSequence=7`、`theme=#111827`；仅验收无代码改动 |
| run 列表 createdBefore 上界（v0.195） | 通过（2026-12-28） | `RunServiceTest` succeeded+createdBefore=base+2s 仅 run_b；`PlatformApiTest` invalid createdBefore 400；SDK query 含 createdBefore；Maven 326/322，Node 23；PostgreSQL 16（端口 55510）**326/326** 全绿并有日志 `target/postgres-acceptance-v0195.log` |
| session 列表 updatedBefore 上界（v0.196） | 通过（2026-12-28） | `SessionServiceTest` updatedBefore=base+1s 仅 sess_a、title=REPORT+updatedBefore=base+2s 得 sess_b/sess_a；`PlatformApiTest` invalid updatedBefore 400；SDK query 含 updatedBefore；Maven 326/322，Node 23；PostgreSQL 16（端口 55511）**326/326** 全绿，日志 `target/postgres-acceptance-v0196.log` |
| 真实浏览器时间上界过滤验收（v0.197） | 通过（2026-12-28） | 0.196 JAR 实跑 exit 0：session `updatedBefore` 近期窗口包含/旧窗口排除、非法 400；run `createdBefore` 同；新增 `sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`；仅验收无代码改动 |
| Web Component isSending 只读 getter（v0.198） | 通过（2026-12-28） | chat 首测试断言发送开始时 `isSending=true`、完成后 false；`.d.mts` 同步；Node 23/tsc 0；无 Java 改动 |
| 真实浏览器 chat isSending 状态验收（v0.199） | 通过（2026-12-28） | 0.196 JAR 实跑 exit 0：发送期间 `chat.isSending===true`、完成后 `false`；新增 `chatIsSendingState=true`，并保持 `chatIdempotencyReplayed=true`/`chatSendReturnedRun=true`；仅验收无代码改动 |
| chat isSending 错误后复位测试（v0.200） | 通过（2026-12-28） | chat 429 错误流程断言 `sendMessage` resolve null 后 `isSending===false`，正常完成流程同样断言 false；仅测试无生产改动；Node 23/tsc 0 |
| 嵌入体验边界与近期增量同步（v0.201） | 文档同步（2026-12-28） | README 当前边界补充 sendMessage/cancel RunView、只读 getters、幂等键、各 limit/时间上界；仍明确无完整 UI/审批面板/跨浏览器矩阵/CSP 验收；无代码改动 |
| 跨 session 当前主体 run 列表（v0.202） | 通过（2026-12-28） | `GET /v1/runs` 按 token 四字段拥有跨 session run，keyset/status/createdAt 上下界；SDK `listOwnedRuns`；H2+服务+API+SDK 测试；Maven 326/322，Node 23；PostgreSQL 16（55512）**326/326** 全绿，日志 `target/postgres-acceptance-v0202.log` |
| 真实浏览器 owned run 列表验收（v0.203） | 通过（2026-12-28） | 0.202 JAR 实跑 exit 0：`listOwnedRuns({status:'succeeded',createdAfter:now-5m,createdBefore:now+1h,limit:50})` 包含刚完成 run，非法 `createdBefore` 返回 400 `invalid_request`；新增 `ownedRunsListed=true`；仅验收无代码改动 |
| run events 截断后续 sequence（v0.204） | 通过（2026-12-28） | `limit` 截断时响应头 `X-AgentX-Run-Event-Next-After` 为最后返回 sequence，未截断无该头并加入 CORS exposedHeaders；SDK `listEventsPage` 返回 `{items,nextAfter}`；Maven 326/322，Node 23；PostgreSQL 16（55513）**326/326** 全绿 |
| 真实浏览器 events 分页响应头验收（v0.205） | 通过（2026-12-28） | 0.204 JAR 实跑 exit 0：`listEventsPage` 截断页 `nextAfter===items[0].sequence`、续取余下 delta 且末页 `nextAfter===null`；新增 `eventsPageCursor=true`；完整 node 证据 `target/browser-acceptance-v0205-full.log`，无代码改动 |
| run approvals 列表 cursor 分页（v0.206） | 通过（2026-12-28） | `GET /v1/runs/{runId}/approvals?limit&cursor` 截断时 `X-AgentX-Approval-Next-Cursor` 为最后 `(createdAt,approvalId)` keyset，无截断无头；沿用 owner/approver 授权与 status/toolName/PENDING 归一化；SDK `listApprovalsPage`；Maven 326/322，Node 23；PostgreSQL 16（55514）**326/326** 全绿 |
| 审批投票历史 cursor 分页（v0.207） | 通过（2026-12-28） | votes GET 新增 `cursor`，`limit` 截断时 `X-AgentX-Approval-Vote-Next-Cursor` 为最后 `(decidedAt,approverExternalUserId)` keyset，无截断无头并加入 CORS exposedHeaders；沿用 run/approval 归属与可见性；SDK `listApprovalVotesPage`；Maven 326/322，Node 23；PostgreSQL 16（55515）**326/326** 全绿 |
| 审批投票 cursor HTTP 路由验收（v0.208） | 通过（2026-12-28） | `ToolApprovalApiTest` 追加第三审批并 quorum 写 voter-a/voter-b 两票；真实 HTTP votes `limit=1` 第一页+头、cursor 第二页+无头、非法 cursor 400；仅测试无生产改动；Maven 326/322；PostgreSQL 16 重跑（55517）**326/326** |
| 真实浏览器 approvals 空页与非法 cursor 验收（v0.209） | 通过（2026-12-28） | 0.208 JAR 实跑 exit 0：Echo run `listApprovalsPage({limit:1})` 返回空 items 且 nextCursor null，非法 cursor 400 `invalid_request`；新增 `approvalsPageCursor=true`；完整证据 `target/browser-acceptance-v0209-full.log`，无代码改动 |
| 审批投票 cursor 编解码边界测试（v0.210） | 通过（2026-12-28） | 新增 `ApprovalVoteCursorTest` 两个测试：含冒号/非 ASCII 的 round-trip；非法 base64/版本/段数/null/空/超长 approver 拒绝；仅测试无生产改动；Maven 基线 **328 run / 324 pass / 4 skipped**，PostgreSQL 16（55518）**328/328** |
| 单个审批详情 GET 与 SDK getApproval（v0.211） | 通过（2026-12-28） | `GET /v1/runs/{runId}/approvals/{approvalId}` 复用 owner/approver 可见性、runId 归属过滤与 PENDING 归一化，未知/越权 404；SDK `getApproval`；Maven 328/324，Node 23；PostgreSQL 16（55519）**328/328** 全绿 |
| 审批详情 PENDING 归一化修复（v0.212） | 通过（2026-12-28） | `ToolApprovalService.get` 之前未调用非 RUNNING run 的 PENDING→CANCELLED 归一化；抽取 `normalizePendingForNonRunning` 让 list/get 共用；新增 API 测试 cancel 后先 GET 单条（在 list 之前）断言 cancelled 非 pending；Maven 328/324；PostgreSQL 16 重跑（55521）**328/328** |
| worker 关闭等待 dispatcher 终止修复（v0.213） | 通过（2026-12-28） | `RunWorker.stop` 在 shutdownNow 后等待 dispatcher 最多 5 秒再处理执行池，避免 poll 线程仍用 SQLite 连接时应用关闭数据源导致临时 DB cleanup 占用；PostgreSQL 16 连跑（55522/55523）两轮 **328/328**；Maven 328/324 |
| RunWorker stop 等待 dispatcher 确定性测试（v0.214） | 通过（2026-12-28） | 新增 `RunWorkerStopTest`：动态代理 RunStore 让 `failExpiredRuns` 忽略中断阻塞，断言 stop 未完成，release 后 6 秒内完成；仅测试无生产改动；Maven 基线 **329 run / 325 pass / 4 skipped**，PostgreSQL 16（55524）**329/329** |
| 真实浏览器单个审批详情缺失 404 验收（v0.215） | 通过（2026-12-28） | 0.214 JAR 实跑 exit 0：Echo run `getApproval(runId,'apr_missing_browser')` 返回 404 `not_found`，输出 `approvalDetailMissing404=true`；完整输出 `target/browser-acceptance-v0215-full.log`；仅验收无代码改动 |
| 同 scope approver 审批详情读取验收（v0.216） | 通过（2026-12-28） | `ToolApprovalApiTest` 用带 `approver` 角色的 carol token（同 tenant/workspace/agent）GET 单条审批详情 200 并见参数；bob 仍 404；仅测试；Maven 329/325，PostgreSQL 16（55525）**329/329** |
| 嵌入 SDK 事件自动翻页迭代器（v0.217） | 通过（2026-12-28） | 新增 `iterateEvents` async generator，循环 `listEventsPage` 并在 `nextAfter=null` 停止，cursor 未前进抛错；Node 23/23、tsc 0；仅 SDK/测试/文档，无 Java 改动 |
| 真实浏览器 iterateEvents 自动翻页验收（v0.218） | 通过（2026-12-28） | 0.217 JAR 实跑 exit 0：`iterateEvents(runId,{pageSize:2})` 遍历 Echo run 全部事件并与 `listEvents` 序列/类型一致，输出 `eventsAutoPaginated=true`；完整证据 `target/browser-acceptance-v0218-full.log` |
| SDK 审批与审批投票自动翻页迭代器（v0.219） | 通过（2026-12-28） | 新增 `iterateApprovals`/`iterateApprovalVotes` async generator，逐页 yield 并在 nextCursor=null 停止，cursor 未前进抛错；Node 23/23、tsc 0；仅 SDK/测试/文档，无服务端改动 |
| SDK 会话与 run 列表自动翻页迭代器（v0.220） | 通过（2026-12-28） | 新增 `iterateSessions`/`iterateRuns`/`iterateOwnedRuns` async generator，透传过滤与分页，cursor 未前进抛错；新增 Node 测试覆盖三页及 query/Auth；Node 基线 **24/24**、tsc 0；无服务端改动 |
| SDK 待审批队列与审计列表自动翻页迭代器（v0.221） | 通过（2026-12-28） | 新增 `iteratePendingApprovals`/`iterateAuditToolCalls` async generator，逐页 yield、nextCursor=null 停止、cursor 未前进抛错；扩展现有 Node mock 覆盖三页与 query/Auth，Node 24/24、tsc 0；无服务端改动 |
| 分页迭代器 cursor 未前进保护测试（v0.222） | 通过（2026-12-28） | 新增 Node 测试覆盖全部 8 个 async iterator 在服务端返回相同 cursor 时抛固定错误且每个只发 1 次请求；SDK 12、Node 基线 **25/25**、tsc 0；仅测试无生产改动 |
| 真实浏览器会话与 run 自动翻页验收（v0.223） | 通过（2026-12-28） | 0.222 JAR 实跑 exit 0：pageSize=1 的 `iterateSessions`/`iterateRuns`/`iterateOwnedRuns` 跨多页读取并逐一对比完整 list，输出 `sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`；完整证据 `target/browser-acceptance-v0223-full.log` |
| SDK 不透明 cursor 多页循环保护（v0.224） | 通过（2026-12-28） | 新增共享 `iterateCursorPages`，已见 cursor Set 检测 7 个 opaque cursor 迭代器的任意重复（含 a→b→a）；扩展 Node 测试验证两页循环抛错；Node 25/25、tsc 0；0.223 JAR 浏览器复验 exit 0 |
| 当前树 Maven/PostgreSQL 基线重验（v0.225） | 通过（2026-12-28） | 多轮 SDK/文档改动后重跑默认 Maven **329 run / 325 pass / 4 skipped**；PostgreSQL 16（55526）**329/329**，容器清理；无源码/测试/配置改动 |
| SDK 事件 cursor 数值合法性校验（v0.226） | 通过（2026-12-28） | `iterateEvents` 要求 nextAfter 非负安全整数且严格递增；mock 畸形 `not-a-number` 只发一次请求即抛固定错误；Node 25/25、tsc 0；0.225 JAR 浏览器复验 exit 0 |
| listEventsPage 边界 cursor 数值校验（v0.227） | 通过（2026-12-28） | 数值校验下沉到 `listEventsPage`，直接调用者也拒绝 `not-a-number` 不返回 NaN；Node guard 测试补充直接 page 断言；Node 25/25、tsc 0；0.225 JAR 浏览器复验 exit 0 |
| Windows Edge/Chrome 双浏览器 smoke（v0.228） | 通过（2026-12-28） | 脚本输出 `AGENTX_BROWSER_NAME`；分别显式运行 Edge 159.0.4402.78 与 Chrome 159.0.8154.113 全套 smoke，均 exit 0；仅验收脚本/输出/文档，无 SDK/服务端改动 |
| README 当前边界同步（v0.229） | 通过（2026-12-28） | 修正 CORS exposed headers 列表（补 Run-Event-Next-After、Approval-Vote-Next-Cursor）；补充 getApproval、自动翻页迭代器、cursor 保护、Edge+Chrome 与已有 AX 树基础检查说明，保留真实未完成边界；仅文档 |
| waitForRun 向 getRun 传递 AbortSignal（v0.230） | 通过（2026-12-28） | `getRun(runId,{signal?})` 将 signal 传入 fetch；`waitForRun` 轮询也传同一 signal，取消可中止在途 GET；Node 测试验证 signal 身份与 AbortError；Node 25/25、tsc 0；Edge 浏览器复验 exit 0 |
| 事件列表与分页迭代 AbortSignal（v0.231） | 通过（2026-12-28） | `listEvents`/`listEventsPage`/`iterateEvents` 接受 signal 并传入 fetch；预中止迭代不发请求，在途分页可中止；Node 25/25、tsc 0；Edge 浏览器复验 exit 0 |
| 其余 SDK 列表与迭代器 AbortSignal（v0.232） | 通过（2026-12-28） | sessions/runs/ownedRuns/approvals/votes/audit/pending 的 list/page/迭代均透传 signal；共享 cursor helper 每轮 throwIfAborted；Node 25/25、tsc 0；Edge 浏览器复验 exit 0 |
| Chrome 当前树 AbortSignal 回归（v0.233） | 通过（2026-12-28） | 显式 Chrome 159 对当前 v0.232 SDK/验收页与 0.225 JAR 运行完整真实无头 smoke，exit 0，`browserName=chrome`；无源码/测试改动 |
| 其余 SDK 读取方法 AbortSignal（v0.234） | 通过（2026-12-28） | `getSession`/`getApproval`/`getCurrentLimits`/`listUserConnections`/`summarizeAuditToolCalls`/`exportAuditToolCalls` 接受 signal 并透传到 fetch；Node 断言 6 次同一 signal；Node 25/25、tsc 0；Edge 复验 exit 0 |
| SDK 写请求 AbortSignal 覆盖（v0.235） | 通过（2026-12-28） | createSession/renameSession/startRun/cancelRun/OAuth 授权三方法/deliverAuditToolCalls/approve/reject/decideBatch 接受 signal 并透传到 fetch；Node 断言 11 次同一 signal；Node 25/25、tsc 0；Edge 复验 exit 0 |
| 当前树 Maven 与 0.235 JAR 浏览器复验（v0.236） | 通过（2026-12-28） | 默认 Maven **329 run / 0 fail / 0 error / 4 skipped**；package 生成 0.235 JAR；以该新 JAR 跑 Edge smoke exit 0；PostgreSQL 沿用 v0.225 基线 |
| Chat 初始请求 AbortSignal 传播（v0.237） | 通过（2026-12-28） | `sendMessage` 将同一 controller.signal 传给 createSession/startRun（连同既有 streamRun/waitForRun）；Node chat 测试断言全部消息请求共用同一 AbortSignal；Node 25/25、tsc 0；Edge 复验 exit 0 |
| Chat Stop 按钮与 runId 生命周期修复（v0.238） | 通过（2026-12-28） | 新消息开始时清空 runId，startRun 返回前 Stop 禁用；收到当前 runId 后才启用；避免无作用或取消旧 run；Node 25/25、tsc 0；Edge 复验 exit 0 |
| Chrome Chat 取消/Stop 回归（v0.239） | 通过（2026-12-28） | 当前 v0.238 组件/验收页与 0.235 JAR 显式 Chrome 159 完整 smoke，exit 0，`browserName=chrome`；无源码/测试改动 |
| SDK 取消契约文档汇总（v0.240） | 通过（2026-12-28） | embed-sdk README 增加 AbortSignal 总览，README 当前边界补 v0.230–v0.238 现状；仅文档/版本，无代码/测试/API/DB 改动 |
| 当前树 PostgreSQL 16 实库复验（v0.241） | 通过（2026-12-28） | v0.240 当前树运行 `verify-postgres.ps1`：**329 run / 0 fail / 0 error / 0 skipped**，`PostgreSQL acceptance passed`，容器清理；日志 `target/postgres-acceptance-v0241.log` |
| SDK 空 opaque cursor 拒绝（v0.242） | 通过（2026-12-28） | `iterateCursorPages` 对非 null 的空/非字符串 nextCursor 抛既有 cursor-stalled 错误，不发空 `cursor=` 下一请求；Node 25/25、tsc 0；Edge 复验 exit 0 |
| SDK 事件 cursor ASCII 数字格式校验（v0.243） | 通过（2026-12-28） | `listEventsPage` 仅接受全 ASCII 数字的事件 next-after 头，再校验非负 safe integer；遍历 7 种坏头 page/iterator 各只 1 请求；Node 25/25、tsc 0；Edge 复验 exit 0 |
| SDK 直接 page 方法空 cursor 头校验（v0.244） | 通过（2026-12-28） | `nextCursorFromHeaders` 让 sessions/runs/owned/approvals/votes/audit/pending page 及 export/deliver 对空 opaque next-cursor 头抛既有 cursor-stalled 错误；Node 直接 `listSessions` 断言 1 请求；Node 25/25、tsc 0；Edge 复验 exit 0 |
| v0.244 当前树 package 与双浏览器复验（v0.245） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.244 JAR（58,621,362 bytes）；以该新 JAR 在 Edge 与 Chrome 当前验收页均 exit 0 |
| SDK SSE 仅消费 message 事件（v0.246） | 通过（2026-12-28） | `streamRun` 记录 SSE event 类型，只 yield 默认/`message` 事件，忽略命名心跳；Node 流插入 `event: heartbeat/data: not-json` 仍通过；Node 25/25、tsc 0；Edge 复验 exit 0 |
| SDK SSE Content-Type 校验（v0.247） | 通过（2026-12-28） | `streamRun` 成功响应必须为 `text/event-stream`（忽略参数/大小写），否则取消 body 并抛固定 `AgentX stream did not return text/event-stream`；Node 200 JSON 断言通过；Node 25/25、tsc 0；Edge 复验 exit 0 |
| Node 第二宿主 SDK 验收复验（v0.248） | 通过（2026-12-28） | 当前 v0.247 SDK 与 0.244 JAR 运行 `verify-embed-sdk-acceptance.ps1`，`EMBED SDK NODE HOST ACCEPTANCE PASSED`、`run.completed`、`lastSequence=7`、`listLimits=true`，exit 0 |
| Chrome SSE 校验回归（v0.249） | 通过（2026-12-28） | 当前 v0.248 SDK 与 0.244 JAR 显式 Chrome 159 完整 smoke，exit 0、`browserName=chrome`；覆盖 v0.246 命名事件过滤与 v0.247 Content-Type 校验 |
| SDK baseUrl 凭据/查询/片段拒绝（v0.250） | 通过（2026-12-28） | 构造时拒绝 URL userinfo 与 query/fragment（允许路径前缀与端口），固定 TypeError 不回显值；Node 3 个坏 URL 断言；Node 25/25、tsc 0；Edge 复验 exit 0 |
| iframe base-url 凭据/查询/片段拒绝（v0.251） | 通过（2026-12-28） | `parseFrameConfig` 与 SDK 同规则拒绝 userinfo、query、fragment，固定 `AgentXFrameConfigError` 不回显值；Node iframe-config 补 3 个坏 URL；Node 25/25、tsc 0；Edge 复验 exit 0 |
| SDK/iframe token 空白与换行拒绝（v0.252） | 通过（2026-12-28） | SDK 构造拒绝空白 token 与 CR/LF token，iframe 配置也拒绝含换行 token；固定文案不回显 token；Node 25/25、tsc 0；Edge 复验 exit 0 |
| 校验加固后 Node 第二宿主复验（v0.253） | 通过（2026-12-28） | 当前 v0.252 SDK 与 0.244 JAR 运行 `verify-embed-sdk-acceptance.ps1`，`EMBED SDK NODE HOST ACCEPTANCE PASSED`、`run.completed`、`lastSequence=7`、`listLimits=true`，exit 0 |
| 校验加固后 Chrome 回归（v0.254） | 通过（2026-12-28） | 当前 v0.253 SDK 与 0.244 JAR 显式 Chrome 159 完整 smoke，exit 0、`browserName=chrome`；覆盖 baseUrl/token 校验加固后的合法输入路径 |
| v0.254 当前树 package 与双浏览器复验（v0.255） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.254 JAR（58,621,369 bytes）；以该新 JAR 在 Edge 与 Chrome 当前验收页均 exit 0 |
| 仅 URL 密码字段的 baseUrl 回归测试（v0.256） | 通过（2026-12-28） | SDK 与 iframe-config 测试新增 `https://:pw@host`（username 为空）credentials 拒绝断言，锁定 authority `@` 检查；仅测试改动，Node 25/25、tsc 0 |
| waitForRun 超时中止挂起轮询（v0.257） | 通过（2026-12-28） | 按剩余 deadline 约束单次 getRun；无 signal 用内部 AbortController 中止挂起 fetch 并抛 wait_timeout，有 signal 保留原 signal 并 race timeout（不 abort caller signal）；Node 25/25、tsc 0；Edge exit 0 |
| waitForRun 超时修复后 Node 第二宿主复验（v0.258） | 通过（2026-12-28） | 当前 v0.257 SDK 与 0.254 JAR 运行 `verify-embed-sdk-acceptance.ps1`，`EMBED SDK NODE HOST ACCEPTANCE PASSED`、`run.completed`、`lastSequence=7`、`listLimits=true`，exit 0 |
| waitForRun 超时修复后 Chrome 回归（v0.259） | 通过（2026-12-28） | 当前 v0.258 SDK 与 0.254 JAR 显式 Chrome 159 完整 smoke，exit 0、`browserName=chrome`；覆盖 waitForRun deadline/挂起 fetch 修复后的合法路径 |
| v0.259 当前树 package 与双浏览器复验（v0.260） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.259 JAR（58,621,377 bytes）；以该新 JAR 在 Edge 与 Chrome 当前验收页均 exit 0 |
| 官方 MCP SDK 本地协议验收复验（v0.261） | 通过（2026-12-28） | 当前树运行 `verify-mcp-sdk-acceptance.ps1`：`OfficialMcpSdkAcceptance` 1/1、BUILD SUCCESS、`OFFICIAL MCP SDK ACCEPTANCE PASSED`，exit 0；本地回环对端非外部 MCP |
| SDK 类型声明 JSDoc 同步（v0.262） | 通过（2026-12-28） | `.d.mts` 补充 baseUrl/token 校验边界与 waitForRun 超时/信号语义；仅类型注释与文档版本改动；Node 25/25、tsc 0 |
| 当前树 PostgreSQL 16 实库复验（v0.263） | 通过（2026-12-28） | `verify-postgres.ps1 -HostPort 55527 -MavenRepoLocal target\build-m2` 在 v0.262 当前树：**329/0/0/0 skipped**，`PostgreSQL acceptance passed`，`agentx-pg-verify` 容器已清理；日志 `target/postgres-acceptance-v0263.log` |
| 当前树 PostgreSQL 备份/恢复演练（v0.264） | 通过（2026-12-28） | `verify-postgres-backup-restore.ps1 -HostPort 55528 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`：**329/0/0/0 skipped**，pg_dump/pg_restore，schema 版本 12、13 表行数一致；容器已清理 |
| Chat 发送结束清理 AbortController（v0.265） | 通过（2026-12-28） | Chat `sendMessage` finally 在仍持有当前 controller 时清空并 `abort()`；发送完成测试断言请求 signal.aborted=true；Node 25/25、tsc 0；Edge exit 0 |
| Chat controller 清理后 Chrome 回归（v0.266） | 通过（2026-12-28） | 当前 v0.265 SDK 与 0.259 JAR 显式 Chrome 159 完整 smoke，exit 0、`browserName=chrome`；覆盖发送结束 abort 清理后的合法路径 |
| v0.266 当前树 package 与双浏览器复验（v0.267） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.266 JAR（58,621,376 bytes）；以该新 JAR 在 Edge 与 Chrome 当前验收页均 exit 0 |
| SDK 禁用响应缓存与重定向（v0.268） | 通过（2026-12-28） | `requestWithMeta`/`streamRun` fetch init 显式 `cache: no-store`、`redirect: error`；测试断言 init；Node 25/25、tsc 0；Node 第二宿主 exit 0；Edge exit 0 |
| SDK fetch 加固后 Chrome 回归（v0.269） | 通过（2026-12-28） | 当前 v0.268 SDK 与 0.266 JAR 显式 Chrome 159 完整 smoke，exit 0、`browserName=chrome`；覆盖 `cache: no-store`/`redirect: error` 合法路径 |
| 服务端 API 响应统一 no-store（v0.270） | 通过（2026-12-28） | WebMvc interceptor 对 `/v1/**` 设置 `Cache-Control: no-store`；CORS 审计响应真实 HTTP 测试断言；Maven 当前树 **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.269 JAR（58,623,476 bytes） |
| API no-store 策略后双浏览器回归（v0.271） | 通过（2026-12-28） | 含 no-store interceptor 的 0.269 JAR 与当前 v0.270 SDK/验收页在 Edge、Chrome 完整真实 smoke，均 exit 0 |
| SSE fetch 加固测试覆盖（v0.272） | 通过（2026-12-28） | SSE 测试包装 fetch 捕获 `streamRun` init，断言 `cache: no-store`、`redirect: error`；仅测试改动；Node 25/25、tsc 0 |
| API no-store 后 PostgreSQL 16 实库复验（v0.273） | 通过（2026-12-28） | `verify-postgres.ps1 -HostPort 55529 -MavenRepoLocal target\build-m2` 在 v0.272 当前树：**329/0/0/0 skipped**，`PostgreSQL acceptance passed`，`agentx-pg-verify` 容器已清理；日志 `target/postgres-acceptance-v0273.log` |
| SDK 重定向拒绝行为测试（v0.274） | 通过（2026-12-28） | 真实 302：`listSessions()` reject 且 `/redirected-target` 未被访问；证明 `redirect: error` 生效；仅测试改动；Node 25/25、tsc 0 |
| v0.274 当前树 package 复验（v0.275） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成含 no-store 策略的 0.274 JAR（58,623,468 bytes） |
| no-store 当前 JAR Node 第二宿主复验（v0.276） | 通过（2026-12-28） | 0.274 JAR + 当前 v0.274 SDK：`EMBED SDK NODE HOST ACCEPTANCE PASSED`、run completed、lastSequence=7、listLimits=true；日志 `target/node-host-v0276.log` |
| 当前 0.274 JAR 双浏览器复验（v0.277） | 通过（2026-12-28） | 当前 v0.274 SDK 与 0.274 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0277*.log` |
| API no-store 后 PostgreSQL 备份/恢复演练复验（v0.278） | 通过（2026-12-28） | `verify-postgres-backup-restore.ps1 -HostPort 55530 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`：**329/0/0/0 skipped**，pg_dump/pg_restore，schema v12、13 表行数一致；容器已清理 |
| 官方 MCP SDK 本地协议验收再次复验（v0.279） | 通过（2026-12-28） | 当前树 `verify-mcp-sdk-acceptance.ps1`：`OfficialMcpSdkAcceptance` 1/1、BUILD SUCCESS、`OFFICIAL MCP SDK ACCEPTANCE PASSED`，exit 0；本地回环对端非外部 MCP |
| v0.279 当前树 package 复验（v0.280） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.279 JAR（58,623,474 bytes） |
| 0.279 JAR Node 第二宿主复验（v0.281） | 通过（2026-12-28） | 当前 0.279 JAR + 当前 v0.279 SDK：`EMBED SDK NODE HOST ACCEPTANCE PASSED`、run completed、lastSequence=7、listLimits=true；日志 `target/node-host-v0281.log` |
| 0.279 JAR 双浏览器复验（v0.282） | 通过（2026-12-28） | 当前 v0.279 SDK 与 0.279 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0282*.log` |
| v0.282 当前树 package 复验（v0.283） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.282 JAR（58,623,469 bytes） |
| 0.282 JAR Node 第二宿主复验（v0.284） | 通过（2026-12-28） | 当前 0.282 JAR + 当前 SDK：`EMBED SDK NODE HOST ACCEPTANCE PASSED`、run completed、lastSequence=7、listLimits=true；日志 `target/node-host-v0284.log` |
| 0.282 JAR 双浏览器复验（v0.285） | 通过（2026-12-28） | 当前 SDK 与 0.282 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0285*.log` |
| v0.285 当前树 package 复验（v0.286） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.285 JAR（58,623,477 bytes） |
| 0.285 JAR Node 第二宿主复验（v0.287） | 通过（2026-12-28） | 当前 0.285 JAR + 当前 SDK：`EMBED SDK NODE HOST ACCEPTANCE PASSED`、run completed、lastSequence=7、listLimits=true；日志 `target/node-host-v0287.log` |
| 0.285 JAR 双浏览器复验（v0.288） | 通过（2026-12-28） | 当前 SDK 与 0.285 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0288*.log` |
| v0.288 当前树 package 复验（v0.289） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.288 JAR（58,623,469 bytes） |
| 0.288 JAR Node 第二宿主复验（v0.290） | 通过（2026-12-28） | 当前 0.288 JAR + 当前 SDK：`EMBED SDK NODE HOST ACCEPTANCE PASSED`、run completed、lastSequence=7、listLimits=true；日志 `target/node-host-v0290.log` |
| 0.288 JAR 双浏览器复验（v0.291） | 通过（2026-12-28） | 当前 SDK 与 0.288 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0291*.log` |
| v0.291 当前树 package 复验（v0.292） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.291 JAR（58,623,462 bytes） |
| 0.291 JAR Node 第二宿主复验（v0.293） | 通过（2026-12-28） | 当前 0.291 JAR + 当前 SDK：`EMBED SDK NODE HOST ACCEPTANCE PASSED`、run completed、lastSequence=7、listLimits=true；日志 `target/node-host-v0293.log` |
| 0.291 JAR 双浏览器复验（v0.294） | 通过（2026-12-28） | 当前 SDK 与 0.291 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0294*.log` |
| v0.294 当前树 package 复验（v0.295） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.294 JAR（58,623,469 bytes） |
| 0.294 JAR Node 第二宿主复验（v0.296） | 通过（2026-12-28） | 当前 0.294 JAR + 当前 SDK：`EMBED SDK NODE HOST ACCEPTANCE PASSED`、run completed、lastSequence=7、listLimits=true；日志 `target/node-host-v0296.log` |
| 0.294 JAR 双浏览器复验（v0.297） | 通过（2026-12-28） | 当前 SDK 与 0.294 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0297*.log` |
| v0.297 当前树 package 复验（v0.298） | 通过（2026-12-28） | 默认 Maven `package` **329/0/0/4 skipped**、BUILD SUCCESS，生成 0.297 JAR（58,623,472 bytes） |
| 迁移脚本 SHA-256 校验（H2/SQLite，v0.56） | 通过（2026-12-25） | `SchemaMigrationTest` 14 个：11 条校验历史、篡改 V1 checksum 拒绝启动、恢复后可启动、缺失行回填；还覆盖 SQLite 重启与多次 migrate；不是签名/恶意 DBA 防护 |
| 嵌入 SDK 第二宿主（Node 22）无头验收 | 通过（2026-12-25） | `scripts/verify-embed-sdk-acceptance.ps1` 启动真实 Echo 服务；Node 宿主签发 embed token 后仅用 SDK：`run_a03d8c558eb846eaaaf9809f2afaac80` completed，`message.delta=4`，回复 `AgentX echo: hello embed sdk` |
| PostgreSQL 16 实库验收 | 通过（2026-12-25） | Docker Desktop 启动后运行 `./scripts/verify-postgres.ps1 -HostPort 55482 -MavenRepoLocal ...`（一次性 `postgres:16-alpine` 容器，已清理）：全量 **326 run / 326 pass / 0 fail / 0 error / 0 skipped**；`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55482/agentx_test` |
| PostgreSQL 16 备份/恢复演练 | 通过（2026-12-25） | `./scripts/verify-postgres-backup-restore.ps1`：全量实库测试后 `pg_dump -Fc`，`pg_restore` 到新库 `agentx_restore`，schema 版本 12、全部 13 个 AgentX 表行数一致；一次性容器已清理；未做 down migration |
| Echo 本地 HTTP smoke | 通过 | 启动真实 Spring Boot 服务，`scripts/acceptance-smoke.ps1` 完整走 token→session→run→events |
| 官方 MCP SDK 本地协议验收 | 通过 | `acceptance/mcp-sdk`（官方 TypeScript SDK Streamable HTTP 服务器）+ `scripts/verify-mcp-sdk-acceptance.ps1`；独立协议对端，非外部 MCP 服务器 |
| 按用户 OAuth 授权码本地验收 | 通过 | v0.38 loopback OAuth provider：PKCE authorize、state 绑定/单次/过期、code 交换、加密存储、refresh、revoke 与按用户凭据；不是真实外部 OAuth 提供商 |
| 真实 AgentScope 在线模型 | 通过（2026-12-25） | 用户配置的 `DASHSCOPE_API_KEY`（仅走环境变量，未写仓库/日志）；`AGENTX_RUNTIME=agentscope`、`qwen-plus` 真实 HTTP smoke：`run_6ffbe9b79bc2435eb934d110391a236c` succeeded，reply `agentx-ok`，`message.delta=2`、`model.usage=1`、`run.completed=1`；未调用工具 |
| 真实模型 + 官方 MCP SDK 本地只读工具链 | 通过（2026-12-25） | `qwen-plus` + `sdk_echo`（`acceptance/mcp-sdk` 官方 SDK 回环服务器，read-only）：`run_b2552455611f48a8810b969d45a2845b` succeeded，reply `agentx-tool`，`message.delta=2`、`model.usage=2`、`tool.call.started=1`、`tool.call.completed=1`；不是外部 MCP 服务器验收 |
| 真实 MCP 服务器 | 阻塞 | 没有可用的 Streamable HTTP MCP 外部端点/凭据；平台回环 fake 与官方 SDK 本地对端已覆盖协议路径 |
| 真实业务系统（HTTP/OpenAPI 连接器） | 阻塞 | 没有可用的业务系统 base URL、凭据和资源权限；仅回环 HTTP 测试服务器已覆盖 |

## 1. 本地自动化基线

```powershell
cd agentx-platform
mvn -s target\local-build-settings.xml test
```

也可以用 `./scripts/verify-postgres.ps1` 在一次性 Docker PostgreSQL 16 中重跑 JDBC/HTTP 实库验收。2026-12-25 在 Docker Desktop 启动后已实际执行：一次性 `postgres:16-alpine` 容器跑全量测试并清理，结果 **326 tests / 0 failures / 0 errors / 0 skipped**（`PostgreSQL acceptance passed`）；本次使用 `-HostPort 55482`、`-MavenRepoLocal` 指向项目 `target/build-m2`，并通过 `MAVEN_ARGS=-s target/local-build-settings.xml` 使用本地 Maven 设置。不要通过修改断言、跳过新迁移或改回内存存储来“消除” skipped。

## 2. Echo HTTP smoke（已验证）

1. 启动一个真实的 Spring Boot 服务：

```powershell
$env:AGENTX_SIGNING_SECRET = "<至少 32 字节的随机值>"
$env:AGENTX_ADMIN_KEY = "<至少 24 字符的随机值>"
mvn -pl agentx-server -am package -DskipTests
java -jar agentx-server\target\agentx-server-0.298.0-SNAPSHOT.jar
```

2. 在另一个终端执行 smoke（管理密钥只走环境变量/参数，不写进脚本或日志）：

```powershell
$env:AGENTX_ACCEPTANCE_ADMIN_KEY = $env:AGENTX_ADMIN_KEY
./scripts/acceptance-smoke.ps1 -BaseUrl http://127.0.0.1:8080 `
  -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY -Message "acceptance smoke"
```

脚本通过公共 HTTP API 签发 embed token、创建会话、启动一次 run、轮询终态并打印事件类型计数；不打印 token、管理密钥、工具参数或工具结果。Echo 运行时应得到 `status=succeeded`，事件包含 `run.queued`、`run.started`、`message.delta`、`run.completed`。

## 3. 真实 AgentScope 模型在线验收（2026-12-25 已通过）

前置：由服务所有者提供的 `DASHSCOPE_API_KEY`（会产生真实费用）。本环境 2026-12-25 已从用户环境变量读取并成功调用一次；**不要**把密钥写入配置文件、命令历史或提交。

```powershell
$env:AGENTX_RUNTIME = "agentscope"
$env:DASHSCOPE_API_KEY = "<provider key>"
$env:AGENTX_AGENTSCOPE_MODEL = "qwen-plus"
$env:AGENTX_AGENTSCOPE_SYSTEM_PROMPT = "You are a helpful enterprise assistant. Be concise and accurate."
$env:AGENTX_AGENTSCOPE_MAX_ITERS = "4"
# 按 2 节方式启动服务后：
./scripts/acceptance-smoke.ps1 -BaseUrl http://127.0.0.1:8080 `
  -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY `
  -Message "Reply with exactly: agentx-ok" -ExpectedReply "agentx-ok" -TimeoutSeconds 180
```

通过标准：run `succeeded`、回复非空（或精确匹配预期）、事件中有真实 `message.delta` 和（如 provider 报告）`model.usage`；检查错误时只记录 `run.error` 的固定安全文案，不把模型原始事件写日志。失败时保留 runId 与事件序列，不要用 Echo 结果替代。

已实测结果（2026-12-25，Asia/Shanghai）：模型 `qwen-plus`；`started run=run_6ffbe9b79bc2435eb934d110391a236c status=queued`；`terminal status=succeeded completedAt=12/25/2026 06:01:40`；`events: message.delta=2, model.usage=1, run.completed=1, run.queued=1, run.started=1`；`tool lifecycle events=0`；`reply: agentx-ok`；`ACCEPTANCE SMOKE PASSED`。本地运行日志为 `target/agentscope-live-smoke.log`（未提交）；本次未使用工具调用，因此不能替代真实 MCP/业务系统工具验收。`DASHSCOPE_API_KEY` 只从用户环境变量加载到服务进程，未写入仓库、命令行参数或输出。

若模型调用工具：在请求配置中启用一个只读工具，提示模型调用它，并在脚本加 `-RequireToolEvents`；出现 `tool.call.started` / `completed`（或 `failed`）才表示工具链路真的经过模型。写工具还必须等待审批，`acceptance-smoke.ps1` 不自动批准。

### 3.1 真实模型 + 官方 MCP SDK 本地只读工具实测（2026-12-25）

已实测一次真实模型工具链：先启动 `acceptance/mcp-sdk/server.mjs`（官方 TypeScript SDK 的 loopback Streamable HTTP 对端，工具 `sdk_echo`），服务启动参数显式启用 `agentx.connectors.mcp`（`servers[0].name=sdk`、`url=http://127.0.0.1:<port>/mcp`、`allowed-tools=sdk_echo`、`read-only-tools=sdk_echo`、`allowed-tenants=acceptance-tenant`），系统提示要求模型调用 `sdk_echo("agentx-tool")`，并给 `acceptance-smoke.ps1` 传 `-RequireToolEvents`。结果：模型 `qwen-plus`，`started run=run_b2552455611f48a8810b969d45a2845b status=queued`，`terminal status=succeeded completedAt=12/25/2026 06:05:27`，`events: message.delta=2, model.usage=2, run.completed=1, run.queued=1, run.started=1, tool.call.completed=1, tool.call.started=1`，`tool lifecycle events=2`，`reply: agentx-tool`，`ACCEPTANCE SMOKE PASSED`。本地日志为 `target/agentscope-mcp-smoke.log`（未提交）。

这证明**真实模型→AgentScope→受控 McpConnector→官方 SDK 独立对端**的只读工具链路实际发生；该对端是 loopback 本地服务器，不等于真实外部 MCP 服务器。未验收 MCP 写工具审批或真实业务 HTTP 系统；这些仍需外部端点与凭据。`DASHSCOPE_API_KEY` 未进入仓库、命令行参数或输出。

## 4. 真实 MCP 服务器验收（当前阻塞）

前置：一个受控的 Streamable HTTP MCP 端点（无 userinfo/query/fragment）、管理员允许的工具清单和必要的静态 bootstrap `headers`/`credential-header` + 宿主 `DelegatedCredentialProvider`。

1. 参照 README「接入 MCP 服务器（v0.25）」配置 `agentx.connectors.mcp.enabled=true` 与 `servers[]`；`allowed-tools` 必须与真实服务器 `tools/list` 一致，`read-only-tools` 必须是子集。
2. 启动服务后，请求一个会驱动模型使用该工具的 prompt，运行：
   ```powershell
   ./scripts/acceptance-smoke.ps1 -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY `
     -Message "<要求模型调用已允许 MCP 工具的提示>" -RequireToolEvents -TimeoutSeconds 180
   ```
3. 通过标准：启动握手/`tools/list` 成功（否则服务 fail-fast）、run 成功、存在工具生命周期事件；若工具是写分类，审批通过后才出现 `executed`，拒绝不得调用上游。任何 `isError`/JSON-RPC/协议错误只返回固定安全失败，不应显示上游正文。

当前没有真实端点/凭据，未执行；回环 `McpTestServer` 只证明协议实现路径，不能替代这一节。

## 5. 真实业务系统连接器验收（当前阻塞）

前置：真实 ERP/CRM 的只读 GET（HTTP 或 OpenAPI 只读导入）和独立写工具（`write-tools`/OpenAPI 写导入或 MCP 写）；最小权限的测试租户/用户凭据；确认上游已做资源级授权且写操作支持幂等键。

1. 先仅配置一个只读工具，运行 read smoke 并加 `-RequireToolEvents`；检查模型返回内容来自真实上游而非 Echo。
2. 再配置一个写工具与审批；发起会触发写工具的 prompt，通过 `GET /v1/runs/{runId}/approvals` 找到 PENDING 并显式批准/拒绝。通过标准：未批准前上游没有副作用；批准后上游收到约定字段与 `approvalId` 派生的幂等 header；拒绝/取消不调用；重复审批相同决定幂等、相反决定 409。
3. 记录上游业务单号/审计证据时不要复制真实客户数据到仓库或验收日志；只保留安全的结果摘要和 runId。

当前没有真实业务端点、凭据和可授权的测试资源，未执行。

## 6. 官方 MCP TypeScript SDK 本地协议验收（已验证，v0.35）

前置：Node 22+、npm（本次使用 Node v22.17.1、`@modelcontextprotocol/sdk` 1.32.3、express 5、zod 4.6.7）。`acceptance/mcp-sdk/server.mjs` 用官方 SDK 创建带 session 的 Streamable HTTP 服务器，注册 `sdk_echo` 与 `sdk_write_note` 两个内存工具；`acceptance/mcp-sdk/package-lock.json` 固定了依赖。

```powershell
cd agentx-platform
./scripts/verify-mcp-sdk-acceptance.ps1 -MavenSettings target\local-build-settings.xml
```

脚本在 loopback 启动 Node 对端并读取随机端口，设置 `AGENTX_MCP_SDK_URL`，显式运行 `OfficialMcpSdkAcceptance`，最后停止 Node 进程。`OfficialMcpSdkAcceptance` 的类名不匹配 Maven 默认 `*Test` 模式，因此**不会进入默认 `mvn test` 的 254 个测试计数**；没有 `node_modules` 时脚本会执行 `npm ci`（首次需要 npm registry/镜像）。

通过标准（本次实测通过）：`McpConnector` 对官方 SDK 服务器完成 `initialize`、`notifications/initialized`、`tools/list`；只读 provider 只返回 `sdk_echo`，写 provider 只返回 `sdk_write_note`；调用分别返回 `sdk-echo:hello-agentx`、`stored:from-agentx`。这验证了平台客户端与**官方 SDK 独立协议实现**的 Streamable HTTP 互操作；它仍是本地回环、内存工具，不是外部真实 MCP 生产服务器，也不是真实模型验收。

## 7. 按用户 OAuth 授权码本地验收（已验证，v0.38/v0.39）

`OAuthUserAuthorizationServiceTest`（H2 + loopback OAuth provider，2 个）：验证 authorize URL/PKCE challenge 与服务器保存的 verifier 匹配、state 绑定主体且单次/过期、错误主体不消费合法 state、code exchange 的 Basic/redirect/verifier、AES-256-GCM 密文保存与解密、按工具允许列表与主体作用域解析凭据、56 秒后 refresh_token 刷新与 rotation、refresh token 调 revoke、以及过短/缺失 encryption key 失败。

`OAuthUserConnectionApiTest`（真实 Spring Boot HTTP + H2 + loopback OAuth provider，1 个）：未带 bearer 401；alice 完成 authorize→complete；bob 使用 alice 的 state 返回 400 且不消费；complete/list 不含 token；bob 列表为空；state 重放 400；未知 provider 404；按用户凭据、revoke 后为空均通过。

`OAuthAuthorizationCodeWiringTest`（2 个，Spring/H2）：启用配置会创建 `OAuthUserAuthorizationService`（也是 `DelegatedCredentialProvider`）和 V8 表；同工具同时映射 client-credentials 与按用户 provider 时启动失败（v0.39）。

以上验收只使用 loopback OAuth provider，未验证任何真实外部 OAuth 提供商/真实用户同意页/真实浏览器回跳；真实 provider 的端点、client 注册、redirect URI 和加密 key 仍需部署方提供。复跑命令：

```powershell
cd agentx-platform
mvn -s target\local-build-settings.xml test
```

## 8. PostgreSQL 16 备份/恢复演练（已验证，v0.47）

```powershell
cd agentx-platform
./scripts/verify-postgres-backup-restore.ps1 `
  -MavenRepoLocal "E:\doc\ai\hc-new\agentx-platform\target\build-m2" `
  -MavenSettings "E:\doc\ai\hc-new\agentx-platform\target\local-build-settings.xml"
```

脚本通过 `verify-postgres.ps1 -KeepContainer` 在一次性 `postgres:16-alpine` 容器（默认 `agentx-pg-backup`，HostPort 55450）跑全量实库测试，然后执行 `pg_dump -U agentx -d agentx_test -Fc`，创建新库 `agentx_restore` 并 `pg_restore --no-owner --exit-on-error`；比较 schema 版本及 `agentx_schema_version`/`agentx_session`/`agentx_run`/`agentx_run_event`/`agentx_run_idempotency`/`agentx_tool_approval`/`agentx_quota_window`/`agentx_cost_window`/`agentx_oauth_authorization_state`/`agentx_oauth_user_connection`/`agentx_audit_siem_cursor`/`agentx_tool_approval_vote`/`agentx_schema_migration_history` 的行数，全部一致才输出 `POSTGRES BACKUP/RESTORE DRILL PASSED`。v0.60 重跑实测：schema 版本 12，恢复后 `agentx_session=1`、`agentx_run=1`、`agentx_run_event=7`、`agentx_run_idempotency=1`、`agentx_audit_siem_cursor=0`、`agentx_tool_approval_vote=0`、`agentx_schema_migration_history=12`，其余表计数与源库一致并在结束时删除容器（新增理由列未被脚本逐列比较）。

这是**恢复演练**而不是迁移回滚：没有 down migration、checksum、时间点恢复或生产定时备份策略；恢复数据后仍应使用目标版本的应用验证。

## 9. 嵌入 SDK 第二宿主无头验收（已验证，v0.49）

```powershell
cd agentx-platform
mvn -s target\local-build-settings.xml -pl agentx-server -am package -DskipTests
./scripts/verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.49.0-SNAPSHOT.jar
```

脚本在随机 loopback 端口启动真实 Spring Boot Echo 服务，使用临时 SQLite 与临时 admin/signing secret；`embed-sdk/acceptance/node-host.mjs` 作为与 Java/Spring 不同的 Node 22 宿主，先用 admin key 换取短时 embed token，然后**只用 `AgentXEmbedClient`**：`createSession → startRun → streamRun`（SSE）→ `waitForRun` → `listEvents`。本次实测输出：`session=sess_9918baec3e664057b31edcdb99a7fe23`、`run=run_a03d8c558eb846eaaaf9809f2afaac80`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。服务进程和临时数据库在 finally 清理，admin/embed token 均未写入日志。

这是第二宿主技术栈的无头 API 验收，不是浏览器 UI 验收；仍未提供 iframe、Web Component 或 UI 皮肤。

## 10. 审计 SIEM 自动调度（已验证，v0.53）

在 v0.45 SIEM 配置（见 README）上增加 `agentx.audit.siem.schedule.enabled=true`、`tenant-id`/`workspace-id`/`agent-id`（1..128 字符）和 `interval-ms`（1000..86400000，默认 60000）。当 `agentx.audit.siem.enabled=true` 且调度开启时，内部 daemon 线程用只读 `auditor` 服务主体读取该作用域的审计元数据，按 `(occurredAt, sequence, runId)` 升序每 tick 最多 `max-rows` 行，并通过既有固定 webhook 发送 JSONL。成功后才在 V9 表 `agentx_audit_siem_cursor` 保存下一页位置；同一行条件 UPDATE 租约（`max(2×interval, request-timeout+5000ms)`）只允许一个实例执行 tick。webhook 失败不推进游标，下一次 tick 自动重试；崩溃窗口是**至少一次**可能导致重复，接收端需去重。手动 `POST /v1/audit/tool-calls/deliver` 不读取也不推进该调度游标。

H2 验证：`AuditSiemSchedulerTest`（2 个：分页前进/失败后同游标重试/新事件接续、其他 owner 持租约跳过）；`JdbcAuditSiemCursorStoreTest`（2 个：升序分页与 scope、单租约/持久游标/条件提交）；`AuditSiemPropertiesTest`（3 个，含调度 scope/interval 和 lease）；`SchemaMigrationTest`（10 个，含 V8→V9 升级）；全套默认 **326 run / 322 pass / 4 skipped**，Docker PostgreSQL 16 **326/326** 通过（`-HostPort 55482`）。没有死信队列、重放 API、游标回退 API、时间范围调度过滤、延迟/积压指标，也没有多实例 PostgreSQL 调度的长时间 soak 验收。

## 11. Prometheus 指标抓取（已验证，v0.54）

`GET /v1/admin/metrics/prometheus` 使用与 `GET /v1/admin/metrics` 相同的 `X-AgentX-Admin-Key` 和 `RuntimeMetricsSnapshot`，返回 Prometheus text 0.0.4、`Cache-Control: no-store`。每次抓取重新查询数据库；标签值转义反斜杠、引号、换行，keys 排序稳定。指标包括 `agentx_runs{status}`、`agentx_tool_events{event_type}`、`agentx_approvals{status}`、`agentx_sessions`、`agentx_run_starts_used_total`、`agentx_tokens_used_total`、`agentx_cost_used_total{currency}`、`agentx_quota_window_rows`、`agentx_oauth_connections`、`agentx_oauth_state_rows`、`agentx_metrics_generated_timestamp_seconds`。没有内置历史时序、rate、告警或 Prometheus 服务端抓取验收；admin key 不进 CORS。H2 测试：`RuntimeMetricsPrometheusTest` 1、`AdminMetricsControllerTest` 2；默认 **326 run / 322 pass / 4 skipped**，Docker PostgreSQL 16 **326/326** 通过（`-HostPort 55482`）。

## 12. 迁移脚本 SHA-256 校验（已验证，v0.56）

`JdbcSchemaMigrator` 在 V11 创建 `agentx_schema_migration_history`，对每个 `db/migration/V*.sql` 的 UTF-8 内容（CRLF/CR 归一化为 LF）计算 SHA-256（64 位小写 hex）。每次启动（包括 schema 已是最新）和每次迁移后都会校验；已记录不符即抛 `AgentX migration checksum mismatch for Vn` 并拒绝启动；缺失记录会自动补齐（V11 升级/写入中断恢复）；未知历史版本会拒绝。它只检测脚本意外变更/资源漂移，不是签名，也不能防拥有 DB/classpath 写权限的攻击者；没有 down migration 或零停机迁移。

H2/SQLite 验证：`SchemaMigrationTest` 14 个（新增 2 个：历史条数/格式/篡改拒绝/恢复、缺失行回填）；全部默认 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（`-HostPort 55482`）。V0.56 备份恢复演练还验证了 schema 11、13 表、`agentx_schema_migration_history=11`。

## 13. 嵌入 SDK 审批辅助方法（已验证，v0.57）

`AgentXEmbedClient` 新增 `listApprovals(runId)`、`listPendingApprovals({limit?,toolName?,externalUserId?,cursor?})`→`{items,nextCursor}`、`approve`、`reject`、`decideBatch`。它们只封装既有公开审批 API（不改变 approver 角色/scope/四眼/quorum/RUNNING 语义），不读取 admin API，不自动批准，不持久化 token。Node 内置 `agentx-embed.test.mjs` 5 个测试覆盖了路径/方法/待办游标响应头/批量请求体；Node 总测试数 9（SDK 5 + Web Component 2 + iframe 2）；Maven 计数保持 326 run / 322 pass / 4 skipped，PostgreSQL 16 实测 326/326。未做真实浏览器审批 UI/可访问性验收。

## 14. 嵌入 token 角色目录（已验证，v0.58）

`agentx.security.allowed-roles` 为空=保留旧有角色名格式校验；非空时只允许最多 64 个唯一合法角色（`[A-Za-z][A-Za-z0-9_.:-]{0,63}`，排序），非法/重复/超量启动失败。`POST /v1/embed-tokens` 请求了目录外角色返回 `400 invalid_request`；已签发 token 不回溯撤销，连接器 `allowed-roles`/访问策略不受此目录限制。`GET /v1/admin/roles` 需 `X-AgentX-Admin-Key`，返回 `{restricted,roles}`，不开放 CORS。H2 测试：`RoleCatalogTest` 2、`EmbedTokenRoleCatalogControllerTest` 1；默认 **326 run / 322 pass / 4 skipped**，Docker PostgreSQL 16 **326/326**（`-HostPort 55482`）；schema 仍 11。

## 15. Web Component 主题皮肤（已验证，v0.59）

`<agentx-chat>` 可选 `theme="light|dark|auto"`（默认 light；auto 跟随 `prefers-color-scheme`），全部颜色通过 `--agentx-chat-*` CSS 变量，保留 `part` 挂点。`agentx-chat.test.mjs` 增加主题变量/observedAttributes 检查（共 3 个），Node 总测试 10；v0.62 另有无头 Edge smoke 验证 dark 变量，但仍没有视觉回归/可访问性验收。默认 Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 16. 审批决定理由（已验证，v0.60）

approve/reject 可带可选 JSON body `{"reason":"..."}`，batch 项也可带 `reason`。理由经 `strip()`，空白为 null，最长 500 字符；batch 在决定任何项前完成全部结构校验。V12 给 `agentx_tool_approval` 加 `decision_reason`、给 `agentx_tool_approval_vote` 加 `reason`；`ToolApprovalView.decisionReason` 返回最终票/决定理由，中间票理由仅存表。理由不进入 SSE/公开事件，且不改变四眼/quorum/RUNNING/scope 权限。H2：`ToolApprovalServiceTest` 8、`SchemaMigrationTest` 14（含 V11→V12、既有迁移 checksum 更新）；默认 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（`-HostPort 55482`）。

## 17. SDK 传递审批理由（已验证，v0.61）

`AgentXEmbedClient.approve/reject` 第三参可传 `{reason}`（只有非 undefined 才发送 JSON body，省略仍无 body）；`decideBatch` 每项可带 `reason`，`ToolApprovalView` 类型补 `decisionReason`。Node `agentx-embed.test.mjs` 仍 5 个测试（扩展验证 reason body、批量 reason、无选项空 body），全 Node 仍 10；无服务端/DB 变更，Maven 沿用 **326 run / 322 pass / 4 skipped**、PostgreSQL 16 **326/326**。

## 18. 真实无头浏览器嵌入验收（已验证，v0.62）

需要 Node 22+、已构建 server jar 和本机 Edge/Chrome；在 Windows 上无头浏览器必须以 wider sandbox 运行。命令：

```powershell
./scripts/verify-browser-embed-acceptance.ps1
```

脚本只把随机静态 origin 加入 `AGENTX_CORS_ALLOWED_ORIGINS`，临时 SQLite/临时浏览器 profile 在 finally 清理。页面从 URL fragment 取得短时 embed token 后立即 `history.replaceState`，SDK 通过真实浏览器 fetch 完成 createSession→startRun→SSE→waitForRun→listEvents；随后 `<agentx-chat theme="dark">` 发送消息并验证 `agentx-run-complete`、用户/助手气泡、echo reply 和 computed `--agentx-chat-bg=#111827`。实测 run：SDK `run_389b08a0fca849a7bdbaa355a12437fb`、chat `run_d4dc5d8651044ab6abf30d90247a3237`；`sdkEvents={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`，`lastSequence=7`。首次运行发现真实浏览器 `fetch` 的 `Illegal invocation`，已通过将保存的 fetch 调用包成箭头函数修复；Node 全部 10 测试仍通过。此 smoke 不是跨浏览器矩阵、iframe 沙箱、可访问性/焦点/对比度或真实外部 MCP 验收，也不改 Maven 计数。

## 19. 真实浏览器 iframe 嵌入 smoke（已验证，v0.63）

同一无头 Edge 验收（`./scripts/verify-browser-embed-acceptance.ps1`）先完成 SDK 与独立 `<agentx-chat theme="dark">`，再创建同源 iframe `agentx-frame.html#base-url&token&title`；检查 iframe `location.hash` 已清除、chat 的 title 来自 fragment、iframe 内 `sendMessage` 收到 `agentx-run-complete` 与正确 echo reply 并渲染气泡。实测 iframe run `run_52198b7810714ee5b2c0ce81c27b774c`，SDK/chat 为 `run_15acc7def703447a9fb878ca194b54bd` / `run_e2b19a5323c5429db7bef4fd24995996`，`lastSequence=7`。测试未启用 iframe `sandbox`（`allow-scripts` 的 opaque origin 不支持当前精确 CORS），因此不是严格 sandbox/CSP 或可访问性验收；不改变 Maven 计数。

## 20. 审批投票历史查询（已验证，v0.64）

`GET /v1/runs/{runId}/approvals/{approvalId}/votes` 读取 V10 `agentx_tool_approval_vote`：返回按 `(decidedAt, approverExternalUserId)` 排序的 `{approverExternalUserId, decidedAt, reason}`。只有 run owner 或同 tenant/workspace/agent 的 approver 可读；未知/run 不匹配/越权均为 404。`ToolApprovalServiceTest` 的 quorum 用例验证 2 票及 `first review`/`second review` 理由与其他租户 404。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 重跑 **326/326**（`-HostPort 55453`，第一次是已知 Windows `PersistenceRestartTest` 的 @TempDir 文件锁 flake，重跑成功；一次性容器已清理）。无 schema/API 变更之外的表变更。

## 21. SIEM 游标状态与手动重放（已验证，v0.65）

admin-key `GET /v1/admin/audit/siem` 返回 `{enabled,scheduleEnabled,cursorPresent,leaseActive,leaseUntil,updatedAt}`（不返回 webhook URL/token/cursor 原文/审计行）；`POST /v1/admin/audit/siem/replay` 只在无未过期租约时清空游标并释放租约（有活跃租约 409），不调用 webhook，下一次调度 tick 从最早事件至少一次重投，可能重复。`JdbcAuditSiemCursorStoreTest` 扩展状态/活跃租约拒绝/过期后清空，新增 `AuditSiemAdminControllerTest` admin-only/字段/409/reset。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 实库 **326/326**（`-HostPort 55482`，一次性容器已清理）。无 schema 迁移。

## 22. 指标阈值告警评估（已验证，v0.66）

`GET /v1/admin/metrics/alerts`（admin-key，不开放 CORS）对每次 `RuntimeMetricsSnapshot` 评估可选阈值。配置 `agentx.alerts.failed-runs-threshold`、`failed-tool-events-threshold`、`pending-approvals-threshold`：null/省略关闭，非负整数，0 表示 >0 触发，负数启动失败；严格 `value > threshold`。返回 `{generatedAt,alerts:[{name,value,threshold}]}`，按 failed-runs、failed-tool-events、pending-approvals 排序；无告警历史、主动投递或用户/事件内容。`RuntimeAlertEvaluatorTest` 验证超阈规则、等值不触发、admin-only、负数启动失败。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，一次性容器已清理）。

## 23. 手动告警 webhook 投递（已验证，v0.67）

启用 `agentx.alerts.webhook.enabled=true` 后路由 `POST /v1/admin/metrics/alerts/deliver` 才存在；配置固定 http(s) `url`（无 userinfo/query/fragment）、可选 `bearer-token`、`request-timeout-ms` 100..60000。admin-key 请求重新评估当前 `RuntimeAlertView`，空 alerts 返回 `{delivered:false,alerts:0}` 且不接触远程；非空才 JSON POST；2xx `{delivered:true,alerts:N}`；非 2xx/IO/超时固定 `500 Alert webhook delivery failed`，不跟重定向、不回显上游 body。请求线程同步，无调度/重试/去重/历史；`AlertWebhookDeliveryServiceTest` 用本地 HttpServer 验证 happy path、空告警、503 与配置；默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`）。无 schema 迁移。

## 24. admin key 轮换验证（已验证，v0.68）

`agentx.security.admin-verification-keys`（`AGENTX_ADMIN_VERIFICATION_KEYS`，逗号分隔）列出仍接受的旧 admin key，active 仍为 `agentx.security.admin-key`；每项≥24 字符且不可重复，非法配置启动失败。轮换需重启：新 active + 旧 verification → 调用方切换 → 移除旧项。旧 key 列表仍有完整 admin 权限，移除后立即失效；无 KMS/热更新/在线撤销。`AdminKeyVerifierTest` 覆盖 active/旧 key 接受、未知 key 固定 401、移除旧 key 后 401、短/重复配置失败。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`）；无 schema 变更。

## 25. 定时告警 webhook 调度（已验证，v0.69）

在 `agentx.alerts.webhook.enabled=true` 下可设 `agentx.alerts.webhook.schedule.enabled=true` 和 `schedule.interval-ms`（1000..86400000，默认 60000）。单 daemon 固定延迟每 tick 调用同一告警投递：无告警不发请求，失败只日志并下一 tick 重试，close 时 shutdownNow。无去重/持久队列/告警历史，持续告警每 tick 都可能重复，重启后会重发。`AlertWebhookDeliveryServiceTest` 第二用例验证 503 tick 不抛且下一 tick 成功、非法间隔拒绝。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`）；无 schema 迁移。

## 26. 模型成本汇总查询（已验证，v0.70）

`GET /v1/admin/costs/summary?from=<ISO UTC>&to=<ISO UTC>`（admin key、不开放 CORS）对 `[from,to)` 的已记录 `model.cost` 事件按 `(modelName,currency)` 汇总；最长 31 天，非法/反向/缺失/超窗/超过 100000 条都 400，不返回截断数据。返回 events、models 的 token/cost 与 `totalByCurrency`，绝不返回用户/run/prompt/结果/参数/事件原文；不是供应商账单/发票/汇率/用户级费用。`JdbcModelCostSummaryStoreTest` 验证 H2 聚合/窗口外排除；`ModelCostReportingServiceTest` 验证 admin-only 与时间窗/格式。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`）；无 schema 迁移。

## 27. 供应商结算 CSV 对账脚本（已验证，v0.71）

`scripts/reconcile-model-costs.ps1 -BaseUrl <url> -From <ISO> -To <ISO> -InvoiceCsv <csv>`（admin key 从 `AGENTX_ADMIN_KEY` 或 `-AdminKey`）或 `-SummaryFile` 读取已保存的 `GET /v1/admin/costs/summary` JSON；CSV 表头必须 `modelName,currency,totalCost`。按 `(modelName,currency.upper)` union 逐组对比 `totalCost`，容差默认 0.000001；全部在容差内输出 `RECONCILIATION PASSED`/exit 0，差异输出 `DIFF`/exit 1；不打印 admin key，非 loopback 要求 https。合成数据实测匹配（m1/USD 0.09、m2/EUR 1.25，币种小写与尾零被规范化）2 OK exit 0；m1 invoice 改 0.10 后 m1 DIFF -0.01 exit 1。该脚本只读、不调整平台成本、不上传供应商账单，不是供应商专属格式/真实账单验证；本轮未改 Java，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 28. 连接器角色目录校验（已验证，v0.72）

当 `agentx.security.allowed-roles` 非空时，`ConnectorRoleCatalogValidator` 启动期校验 HTTP 手写 `tools`/`write-tools`、`openapi`/`openapi-write` 与 MCP `servers[]` 的 `allowed-roles` 必须属于目录，否则 `IllegalArgumentException` 并指出配置位置；空目录保持不限制。运行时授权/策略顺序不变，且不校验 access-policy 角色匹配器。`ConnectorRoleCatalogValidatorTest` 覆盖合法 HTTP role、HTTP/MCP 目录外角色失败与空目录；默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`）；无 schema 迁移。

## 29. 会话列表分页（已验证，v0.73）

`GET /v1/sessions?limit=&cursor=` 使用 embed bearer token 的 tenant/workspace/agent/externalUserId 精确过滤，默认 limit 50、范围 1..200，`(updatedAt DESC, sessionId DESC)` keyset；下一页只用 `X-AgentX-Session-Next-Cursor` 头（CORS exposed），非法 limit/cursor 返回 400。`SessionServiceTest` 覆盖两页/owner scope/非法参数；`JdbcSessionRepositoryListTest` 覆盖 H2 DESC、keyset 和 scope；`CorsApiTest` 断言 Session 游标头暴露。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`）；无 schema 迁移。

## 30. 嵌入 SDK 会话列表（已验证，v0.74）

`AgentXEmbedClient.listSessions({limit?,cursor?}={})` 只调公开 `GET /v1/sessions`，只发 caller 的 embed token，query 仅在参数非 undefined/null 时出现；返回 `{items,nextCursor}`，`nextCursor` 来自 `X-AgentX-Session-Next-Cursor`（无则 null）。不自动翻页/重试，不绕过服务端 scope/limit/cursor 校验。`agentx-embed.test.mjs` 新用例验证 `?limit=25`、`?limit=1&cursor=next%2Fwith+space` 编码、Authorization 与响应头解包；Node 总 **11**（6+3+2）。本轮无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 31. Web Component 会话续接（已验证，v0.75）

`<agentx-chat session-id="sess_...">` 可选；trim 非空时首条消息直接 `startRun(sessionId, message)`，不调用 `createSession`，空/空白视作未设置。非发送中属性变化清空消息/状态并切 session；发送中不切换。`newSession()` 清除 `_sessionId` 并移除 `session-id` 属性，随后回归新建。`agentx-chat.test.mjs` 验证 `agentx-run-started.sessionId=sess_resume`、无 `POST /v1/sessions`、属性清理；chat 4 个、Node 总 **12**。无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**；不提供会话删除/历史回填。

## 32. 真实浏览器验收覆盖会话列表（已验证，v0.76）

更新 `embed-sdk/acceptance/browser-host.html`：SDK 在 `listEvents` 之后调用 `listSessions({limit:50})`，断言返回列表包含刚创建的 sessionId，输出增加 `sessionsListed=true`；让真实浏览器覆盖 v0.73 的分页列表和 v0.74 的 SDK cursor 解包，并读取 CORS exposed `X-AgentX-Session-Next-Cursor`。本次重新构建 0.75.0 jar（本轮只改验收页，随后版本升 v0.76）并运行 `./scripts/verify-browser-embed-acceptance.ps1`（Edge headless + CDP，临时 SQLite/静态 origin/profile，已清理）：`BROWSER SDK ACCEPTANCE PASSED`，`sessionsListed=true`，SDK `run_1fd3a5caf88044f39fb6f60c161fd750`、chat `run_e8efc104e0be4843b19eb84b7a169e1e`、iframe `run_e87d9dda05f44380b6def74c405ce297`，`sdkEvents={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`，`lastSequence=7`，theme `#111827`，reply `AgentX echo: hello browser sdk`。仍不是跨浏览器矩阵、严格 iframe 沙箱/CSP 或可访问性验收；本轮无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 33. 访问策略角色目录校验（已验证，v0.77）

非空 `agentx.security.allowed-roles` 也会启动期遍历 `agentx.connectors.access-policy.rules[].roles`；目录外角色抛 `IllegalArgumentException` 并指出 `rules[i].roles`，空目录不限制。仅配置一致性校验，策略判定/deny 优先/运行时角色快照/审批不变。`ConnectorRoleCatalogValidatorTest` 增加 access-policy roles 合法/非法用例。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 最终 **326/326**（`-HostPort 55482`，一次性容器已清理）。该轮前两次 PostgreSQL 分别遇到已知 Windows `@TempDir` 清理错误和 `AuditSiemSchedulerTest` 偶发回环 HTTP 失败，原样重跑后通过，未改断言/扩大跳过。

## 34. Web Component 基础可访问性语义（已验证，v0.78）

`<agentx-chat>` 的 chat 根新增 `role="region"`、`aria-labelledby="agentx-chat-title"`（title span 有同名 id）、`aria-busy`；messages 为 `role="log"`/`aria-live="polite"`/`aria-relevant="additions text"`；actions 为带 label 的 group；button/textarea 有 `:focus-visible` outline；textarea 保留 `aria-label="Message"`。`_setBusy` 同时设置 textarea/root 的 `aria-busy=true|false`。`agentx-chat.test.mjs` 第 5 用例在 jsdom 断言这些语义及 busy true→false；当前 Node **13**（6+5+2）通过。**不是**完整键盘、屏幕阅读器、对比度或真实浏览器 a11y 审计；无服务端/DB/Maven 变化，仍为 **326 run / 322 pass / 4 skipped** 与 PostgreSQL 16 **326/326**。

## 35. 浏览器验收基础可访问性语义（已验证，v0.79）

无头 Edge/Chrome 的 `browser-host.html` 在挂载 `<agentx-chat>` 后检查 `.chat` 的 role=region、aria-labelledby 指向 `title=Browser acceptance`、初始 aria-busy=false；messages 的 log/polite/additions text、status role、textarea Message、actions group label；`sendMessage` 后立即 aria-busy=true，`agentx-run-complete` 且 await send 后恢复 false。输出 `a11ySemantics=true`。本次实测 `BROWSER SDK ACCEPTANCE PASSED`，`sessionsListed=true`、`lastSequence=7`、theme `#111827`、reply `AgentX echo: hello browser sdk`；SDK run `run_4a4f08d7d2d64612bcf734b1580d6dbb`、chat run `run_2b731a3b7bcb44ada147d5ac4f14916c`、iframe run `run_323b2750ff5e44dfb3dcb1a6c90719fe`。临时 SQLite/origin/profile 已清理。仍不是完整键盘/屏幕阅读器/对比度/a11y 审计或跨浏览器矩阵；无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 36. 会话运行列表分页（已验证，v0.80）

`GET /v1/sessions/{sessionId}/runs?limit=&cursor=` 需要 embed bearer token；先经 `SessionService.requireOwned` 校验精确 tenant/workspace/agent/externalUserId 所有权（未知/越权 session 404），然后列该 session 的 `RunView[]`。按 `(createdAt DESC, runId DESC)` keyset；limit 默认 50、1..200；有更多才用 `X-AgentX-Run-Next-Cursor` 头（CORS 暴露），非法 limit/cursor 400。`RunServiceTest` 验证两页 `(run_c,run_b)/(run_a)`、BOB 404、非法参数；`JdbcRunStoreListBySessionTest` 验证 H2 keyset/session 隔离；`CorsApiTest` 断言 Run 游标头。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移。不返回 input/prompt/工具参数/结果/审批 detail。

## 37. 嵌入 SDK 运行列表（已验证，v0.81）

`AgentXEmbedClient.listRuns(sessionId, {limit?,cursor?}={})` 只调 `GET /v1/sessions/{encoded sessionId}/runs`，返回 `{items,nextCursor}`；`nextCursor` 来自 `X-AgentX-Run-Next-Cursor`（缺失 null）。只发送非 null query 与调用方 embed token；不自动翻页/重试，不绕过服务端 owner/limit 1..200/cursor 校验。`agentx-embed.test.mjs` 新用例验证 path、`?limit=25`、`?limit=1&cursor=next%2Fwith+space`、Bearer 与 Run header 解包；Node 总 **14**（7+5+2）通过。本轮无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 38. 真实浏览器验收覆盖运行列表（已验证，v0.82）

更新 `embed-sdk/acceptance/browser-host.html`：真实 SDK flow 在 `listSessions` 后调用 `client.listRuns(session.sessionId,{limit:50})`，断言返回 items 包含 `started.runId`，输出 `runsListed=true`；顺带在真实浏览器验证 v0.80 API、v0.81 SDK 路径/解包与 CORS `X-AgentX-Run-Next-Cursor` 暴露。重新构建 0.81.0 server jar 后运行 `./scripts/verify-browser-embed-acceptance.ps1`（Edge headless + CDP，临时 SQLite/origin/profile 已清理）：`BROWSER SDK ACCEPTANCE PASSED`，`runsListed=true`、`sessionsListed=true`、`a11ySemantics=true`、`lastSequence=7`、theme `#111827`、reply `AgentX echo: hello browser sdk`；SDK `run_6807049e50664a76b859cae9f0779b36`、chat `run_809e7325435d4456af93d42e968f24f5`、iframe `run_e203c7c59dd44dfa87d6c812a3bcb57c`。仍为 smoke，不是跨浏览器矩阵/严格 sandbox/CSP/完整 a11y 验收；无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 39. 嵌入 SDK 审批投票历史（已验证，v0.83）

`AgentXEmbedClient.listApprovalVotes(runId, approvalId)` 只调公开 `GET /v1/runs/{runId}/approvals/{approvalId}/votes`（两个 ID 都 encodeURIComponent，使用 caller embed token）。返回 `ApprovalVoteView[]`（`approverExternalUserId/decidedAt/reason`）；可见性仍由服务端 owner/同 scope approver 检查、未知/越权 404。`agentx-embed.test.mjs` 现有审批辅助用例中增加 votes 调用，断言 GET 路径、Bearer 和字段；Node 14（7+5+2）通过。无服务端/表/迁移/事件变化，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 40. 嵌入 SDK 当前配额查询（已验证，v0.84）

`AgentXEmbedClient.getCurrentLimits()` 只调公开 `GET /v1/limits/current`（无 query/body），只发 caller embed token；返回当前 bearer 主体的 `{runStarts,tokens:{limit,used,windowStart,windowEnd},cost:{currency,limit,used,windowStart,windowEnd}}`，不消费计数、不返回身份/token、不改变配额窗口。`.d.ts` 同步 `QuotaWindowLimit`/`QuotaCostLimit`/`CurrentLimitsView`。`agentx-embed.test.mjs` 新用例验证 GET 路径/Bearer/窗口字段；Node 总 **15**（8+5+2）通过。无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 41. 嵌入 SDK 用户 OAuth 连接辅助（已验证，v0.85）

`AgentXEmbedClient` 新增 `listUserConnections()`/`startUserAuthorization(provider)`/`completeUserAuthorization(provider,{state,code})`/`revokeUserConnection(provider)`，分别映射既有公开 `GET /v1/oauth/user-connections`、`POST .../{provider}/authorize`、`POST .../complete`、`POST .../{provider}/revoke`；provider 经 encodeURIComponent，只发 caller embed token，complete body 原样 `{state,code}`，响应为既有连接/授权 View（不含 token 明文）。`.d.ts` 同步 `OAuthUserConnectionView`/`OAuthAuthorizationStartView`。`agentx-embed.test.mjs` mock 四端点验证方法/路径/Bearer/body/字段；Node 总 **16**（9+5+2）通过。服务端 PKCE/state 消费/主体/scope 校验不变；无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 42. 嵌入 SDK 审计查询辅助（已验证，v0.86）

`AgentXEmbedClient.listAuditToolCalls(options)` 只调公开 `GET /v1/audit/tool-calls`，按非 undefined/null 参数追加 limit/runId/externalUserId/toolName/eventType/from/to/cursor query，返回 `{items,nextCursor}`，nextCursor 取 `X-AgentX-Audit-Next-Cursor`；`summarizeAuditToolCalls(options)` 只调 `GET /v1/audit/tool-calls/summary`，返回既有聚合计数/tools。`.d.ts` 导出 ToolCallAuditView/ToolCallAuditToolSummaryView/ToolCallAuditSummaryView。服务端仍要求 auditor 角色与 token scope；无服务端/表/迁移/事件变化。`agentx-embed.test.mjs` 新用例验证过滤 query 编码、GET/Bearer、header 解包、summary 的 runId/from/to query 与字段；Node 总 **17**（10+5+2）通过。无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 43. MCP 工具目录显式刷新（已验证，v0.87）

`McpConnector.refreshTools()` 重新连接配置 servers、initialize/listTools，只绑 allowed-tools 且沿用 read-only-tools 分类；全部成功后原子替换 volatile snapshot 并返回 counts，失败保留旧快照；旧工具 provider 读取新 snapshot。`POST /v1/admin/connectors/mcp/refresh`（admin key only，无 CORS）成功返回 `McpRefreshView{refreshed:true,servers,readOnlyTools,writeTools}`，无 connector 404、无/错 key 401、刷新失败固定 500 `MCP tool refresh failed`（日志仅异常类名）。不修改配置/allowlist/role/scope/审批、不调用工具，不实现 `tools/list_changed` 推送或自动调度。`McpConnectorTest.explicitRefreshReplacesSnapshotAndFailureKeepsLastGoodTools` 与 `McpConnectorAdminControllerTest` 已覆盖。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移。

## 44. MCP 工具目录定时刷新（已验证，v0.88）

`agentx.connectors.mcp.refresh.enabled=true` + `interval-ms` 1000..86400000（默认 60000），仅在 MCP enabled 时注册 `McpRefreshScheduler` Bean（initMethod=start, destroyMethod=close）。单 daemon 固定延迟 tick 调用 `McpConnector.refreshTools()`，成功记计数，失败只记异常类名并保留旧快照等下一 tick；close shutdownNow。无持久队列/去重/历史/`tools/list_changed` 推送处理；配置修改仍重启。`McpConnectorTest.schedulerTickRefreshesCatalogAndIntervalIsBounded` 验证 tick 后描述 First→Scheduled、interval<1000 拒绝、close 幂等。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移。

## 45. 嵌入 SDK 审计导出辅助（已验证，v0.89）

`AgentXEmbedClient.exportAuditToolCalls({format?,maxRows?,runId?,externalUserId?,toolName?,eventType?,from?,to?,cursor?})` 只调 `GET /v1/audit/tool-calls/export`，只发 caller embed token/非 undefined-null query；按文本返回 `{text,contentType,nextCursor}`，nextCursor 仅取 `X-AgentX-Audit-Next-Cursor`（缺失 null），不强制 JSON 解析 CSV/JSONL。非 2xx 仅从 JSON msg/code 构造 `AgentXEmbedError`，非 JSON body 不回显。服务端仍要求 auditor 角色/scope 并执行 CSV 公式中和/转义/maxRows/cursor。`.d.ts` 同步。`agentx-embed.test.mjs` 审计用例 mock 导出，断言 query 编码、GET/Bearer、CSV 文本、Content-Type、`export-next`；Node 总 **18**（11+5+2）通过。无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 46. MCP 刷新状态只读查询（已验证，v0.90）

`GET /v1/admin/connectors/mcp/status`（admin key only，无 CORS）返回 `McpRefreshStatusView{servers,readOnlyTools,writeTools,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError}`；counts 是当前 published snapshot，lastError 仅最近失败异常类名（成功清空），不含 server/tool 名、配置或上游正文。无 connector 404、无/错 key 401；只读，不触发 refresh/工具。`McpConnector.refreshStatus()` 由构造成功发现初始化；`refreshTools` 成功更新 counts/attempt/success 清 lastError，失败保留旧 counts/lastSuccess 并记录 attempt/failure/类名再抛出。`McpConnectorTest.explicitRefreshReplacesSnapshotAndFailureKeepsLastGoodTools` 与 `McpConnectorAdminControllerTest` 已扩展断言。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 47. 配额配置只读查询（已验证，v0.91）

admin-key-only `GET /v1/admin/limits`（不开放 CORS）读取启动时绑定的 `RunLimitPolicy`、`QuotaLimitOverridesProperties.toOverrides()` 与 `ModelCostEstimator.currency()`，返回 `AdminLimitsView`：`base.runStarts{max,windowSeconds}`、`base.tokens{max,windowHours}`、`base.cost{max,windowHours}`、`currency` 及配置顺序 `overrides[{tenantId,workspaceId,agentId,externalUserId,maxRunStarts,maxTokens,maxCost}]`（null 表示未约束/继承）。只读配置，不返回用量/身份/token/审计，不修改/重置配额；无/错 admin key 401。`AdminLimitsControllerTest` 验证视图/空继承/401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 48. 聊天组件键盘取消（已验证，v0.92）

`<agentx-chat>` 消息 textarea 增加 `aria-keyshortcuts="Escape"`；发送中按 Escape `preventDefault()` 后调用既有 `cancel()`（`cancelRun(runId)`），非 sending 忽略；Enter 发送与 Shift+Enter 换行不变。不改变服务端授权/取消传播/SSE/状态机。`agentx-chat.test.mjs` 新增用例断言 aria-keyshortcuts、模拟发送中 Escape 后 runId 取消、事件被 preventDefault 与状态 `Cancelling…`；Node 总 **19**（11+6+2）通过。无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 49. MCP 工具目录只读查询（已验证，v0.93）

admin-key-only `GET /v1/admin/connectors/mcp/tools`（不开放 CORS）从 `McpConnector.toolCatalog()` 的当前 volatile servers 快照按序返回 `[{serverName,toolName,readOnly}]`；只含名称与分类，不含 schema/描述/参数/结果/配置；不触发刷新/不调用工具。无 connector 404、无/错 key 401；空 allowlist 可返回空数组。`McpConnectorTest.explicitRefresh...` 增加初始/失败后 catalog 断言；`McpConnectorAdminControllerTest` 增加 tools 401/404。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 50. 嵌入签名密钥环只读查询（已验证，v0.94）

admin-key-only `GET /v1/admin/embed-keys`（不开放 CORS）返回 `{activeKeyId,verificationKeyIds}`；`EmbedTokenService.activeKeyId()` 取活跃签名 key id，`verificationKeyIds()` 按配置顺序返回额外验证 key ids（不含 active）。只暴露公开 key id，不返回 signing secret/token/admin key，不签发/验证/轮换/重载/撤销 key，不改变 key ring/签名/验证语义。`EmbedSigningKeysControllerTest` 用合成签名密钥验证 active `k2`/verification `k1` 只读返回与无/错 admin key 401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 51. 嵌入 SDK SIEM 审计投递辅助（已验证，v0.95）

`AgentXEmbedClient.deliverAuditToolCalls({runId?,externalUserId?,toolName?,eventType?,from?,to?,cursor?})` 只 `POST /v1/audit/tool-calls/deliver`，无请求体，仅非 undefined/null query，只发 caller embed token；解包 JSON `{delivered,rows}` 与 `X-AgentX-Audit-Next-Cursor` 返回 `{delivered,rows,nextCursor}`（缺失 null）。服务端仍要求 auditor 角色/token scope/已配置固定 webhook、只投递 7 字段元数据；手动投递可能重复，不自动翻页/重试，不新增/修改服务端路由、表、迁移或事件。`agentx-embed.test.mjs` 审计 helper 用例增加 POST/query/Bearer/响应/next cursor mock 断言；Node 总 **19**（11+6+2）通过。无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 52. admin key 验证环计数查询（已验证，v0.96）

admin-key-only `GET /v1/admin/admin-keys`（不开放 CORS）返回 `{acceptedKeyCount,verificationKeyCount}`：`AdminKeyVerifier.acceptedKeyCount()` 为 active + 额外旧 key 总数，`verificationKeyCount()` 为额外旧 key 数（size−1）。只返回计数，不返回 key 值/摘要/key id/token/验证结果；不新增/轮换/撤销/重载 key，不改常数时间校验、401 文案或旧验证 key 的完整 admin 权限语义。`AdminKeyRingControllerTest` 用合成 active + 2 旧 keys 验证 3/2 与无/错 key 401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 53. SIEM 调度运行态只读查询（已验证，v0.97）

admin-key-only `GET /v1/admin/audit/siem/runtime`（不开放 CORS）返回 `{scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastRows,lastLeaseSkipped}`。`AuditSiemScheduler.runtimeStatus()` 的 volatile 内存态由 runOnce 更新：attempt 开始记录；未取得 DB 租约置 `lastLeaseSkipped=true`；成功（含空页）记录 success/lastRows 并清 lastError；异常记录 failure/异常类名后重抛。调度器不存在时 present=false/其余空0；只读，不触发 tick/webhook、不返回 webhook URL/token/审计行，不是持久投递历史/队列。既有投递/租约/游标/重放语义不变。`AuditSiemSchedulerTest` 扩展成功/失败/跳过断言；新增 `AuditSiemRuntimeControllerTest` 401 与 disabled 视图。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 54. Edge/Chrome 双浏览器 smoke（已验证，v0.98）

同一当前 `agentx-server-0.97.0-SNAPSHOT.jar` 构建先后运行 `./scripts/verify-browser-embed-acceptance.ps1`（默认 Edge）与加 `-BrowserPath 'C:\Program Files\Google\Chrome\Application\chrome.exe'` 的 Chrome 运行；两者都输出 `BROWSER SDK ACCEPTANCE PASSED`、`lastSequence=7`、`sessionsListed=true`、`runsListed=true`、`a11ySemantics=true`、`theme=#111827`、`reply=AgentX echo: hello browser sdk`。Edge：SDK `run_3a372348d8384357bc5da8cdef89e12b`、chat `run_4fa071a54ed24a19a5d31d0234dd2c67`、iframe `run_b165bb5ff7144098b325ecc2c7727b82`；Chrome：SDK `run_0934c865d1e04d378afc1705c1706d3f`、chat `run_94b144f3d8e94b9caefa7535f132bb85`、iframe `run_422c0bd090e24c748e5a9332dcc471d2`。日志 `target/browser-acceptance-v098-edge.log` 与 `target/browser-acceptance-v098-chrome.log`；临时 SQLite/静态 origin/profile 已由脚本清理。仍是 Edge+Chrome 的 Chromium smoke，不是 Firefox/Safari 跨浏览器矩阵/严格 sandbox/CSP/完整可访问性验收。无代码/Maven 变化：Maven 仍 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 仍 **326/326**。

## 55. 双浏览器验收包装脚本（已验证，v0.99）

运行 `./scripts/verify-browser-embed-acceptance-matrix.ps1 -ServerJar <jar>`：自动解析已安装 Edge/Chrome（可 `-EdgePath`/`-ChromePath` 覆盖，缺失则失败），顺序调用既有单浏览器脚本并各自写 `target/browser-acceptance-matrix-edge.log` 与 `target/browser-acceptance-matrix-chrome.log`；仅当日志含 `BROWSER SDK ACCEPTANCE PASSED` 才继续，最终输出 `BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome`。本次使用当前 `0.97.0-SNAPSHOT` jar：Edge SDK `run_554f18bcb6fc409b810f5a746a9f9b52`、Chrome SDK `run_ad68cf757165479b9871f73a90198daf`，两次 `lastSequence=7`/`sessionsListed=true`/`runsListed=true`/`a11ySemantics=true`/`theme=#111827`；总日志 `target/browser-acceptance-v099-matrix.log`。底层临时 SQLite/静态 origin/profile 清理不变；不增测试数：Maven 仍 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 仍 **326/326**。仍为 Edge+Chrome Chromium smoke，不是 Firefox/Safari/严格 sandbox/CSP/完整 a11y 验收。

## 56. 告警 webhook 调度运行态只读查询（已验证，v0.100）

admin-key-only `GET /v1/admin/metrics/alerts/runtime`（不开放 CORS）返回 `{webhookEnabled,scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastDelivered,lastAlerts}`。`AlertWebhookScheduler.runtimeStatus()` 记录最近 tick 的尝试/成功/失败时间、异常类名（成功清空）、最近成功投递结果（含无 firing 告警的 delivered=false/alerts=0）；保留 2 参兼容构造器，3 参可注入 Clock。调度器不存在时 present=false/时间与错误 null/false/0；只读，不触发 deliver/webhook、不返回 webhook URL/token/告警 payload，不是持久历史/队列。`AlertWebhookDeliveryServiceTest` 扩展失败/成功状态断言；新增 `AlertWebhookRuntimeControllerTest` 401 与 disabled 视图。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 57. 告警配置只读查询（已验证，v0.101）

admin-key-only `GET /v1/admin/metrics/alerts/config`（不开放 CORS）读取 `AlertThresholdsProperties` 与 `AlertWebhookProperties`，返回 `AlertConfigurationView{failedRunsThreshold,failedToolEventsThreshold,pendingApprovalsThreshold,webhookEnabled,webhookUrlConfigured,webhookRequestTimeoutMs,webhookScheduleEnabled,webhookScheduleIntervalMs}`；阈值 null 关闭；仅返回 URL 是否配置的布尔值，不返回 URL/bearer token/告警 payload；不调用 `toSettings()/scheduleInterval()`、不评估/投递、不改配置；无/错 admin key 401。`AlertConfigurationControllerTest` 覆盖字段、未启用 false 与 401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 58. MCP 刷新调度配置只读查询（已验证，v0.102）

admin-key-only `GET /v1/admin/connectors/mcp/schedule`（不开放 CORS）从 Environment 读 `agentx.connectors.mcp.enabled`/`refresh.enabled`/`refresh.interval-ms`（缺省 60000），并通过 `ObjectProvider<McpRefreshScheduler>` 返回 schedulerPresent，形成 `McpScheduleView{mcpEnabled,refreshEnabled,refreshIntervalMs,schedulerPresent}`；只读，不返回 server/tool/详情、不触发刷新、不新增/修改 scheduler、无表/迁移/事件；无/错 admin key 401。`McpScheduleControllerTest` 覆盖显式 true/true/30000、缺省 false/false/60000、schedulerPresent=false 与 401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 59. iframe session-id 续接（已验证，v0.103）

`agentx-frame-config.mjs` 的 `parseFrameConfig` 读取可选 `session-id`（trim，非空≤160；超长安全 `AgentXFrameConfigError`，不回显 token；缺省不返回字段）；`agentx-frame.html` 清除 fragment 后把非空值设到 `<agentx-chat>`，沿用 v0.75 的首条消息直接 `startRun(sessionId,message)`、不 createSession；服务端仍校验 owned session。`iframe-config.test.mjs` 增至 3 个（可选解析/缺省、超长拒绝）。`browser-host.html` iframe fragment 携带 SDK 创建的 `session.sessionId`，断言组件属性与 `frameRun.sessionId` 同该会话。用 `agentx-server-0.102.0-SNAPSHOT.jar` 跑双浏览器包装：Edge SDK `run_2791811733ca4cd3a44eafa3ac21e5ce`/chat `run_c9eb885e6cb04fcab87e7bce6f1371af`/iframe `run_9a819e649e784b6eaab884244d7b12b7`；Chrome SDK `run_f8de71d259b3435c9dfe6b45f1d542da`/chat `run_4a1af064dcb0448482d87c26cf7f1d73`/iframe `run_2a25d5738a52478388d63f6798190d68`；均 `BROWSER MATRIX OK`。日志 `target/browser-acceptance-v0103-matrix.log`。Node 总 **20**（11+6+3）；无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 60. iframe theme 透传（已验证，v0.104）

`parseFrameConfig` 读取可选 `theme`（trim；仅 `light`/`dark`/`auto`，其他非空值安全 `AgentXFrameConfigError`，缺省不返回字段）；`agentx-frame.html` 清除 fragment 后把非空值设到 `<agentx-chat>` 同名属性，组件既有主题 CSS 变量/`prefers-color-scheme` 语义不变。`iframe-config.test.mjs` 增至 4 个（theme 取值/缺省/非法）。`browser-host.html` iframe fragment 加 `theme=dark`，断言 iframe chat 的 theme 属性与 computed `--agentx-chat-bg=#111827`。用 `agentx-server-0.103.0-SNAPSHOT.jar` 跑双浏览器包装：Edge SDK `run_9a71ef4a32f74521b2df5bb113909e76`/chat `run_9d96bc582ab84c0f8fb015567e739509`/iframe `run_5001bfb6ed2c4848b5878b92f677522d`；Chrome SDK `run_9ac4189d88f3485594e14927f87eb5e7`/chat `run_780110cd8a8f4eb1bc3d64c777d25231`/iframe `run_c8f1a9d8e39049edb25df774b18027fe`；均 `BROWSER MATRIX OK`。日志 `target/browser-acceptance-v0104-matrix.log`。Node 总 **21**（11+6+4）；无 Java/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 61. OAuth 配置只读目录（已验证，v0.105）

admin-key-only `GET /v1/admin/oauth/configuration`（不开放 CORS）读取 enabled 配置及可选 `OAuthClientsProperties`/`OAuthAuthorizationCodeProperties`，返回 `OAuthConfigurationView{sharedClientsEnabled,sharedClients[],userAuthorizationEnabled,userProviders[]}`（按 name 排序）。共享 client 仅 name/allowedTools/scopes/tokenUriConfigured/revocationUriConfigured/expirySkewSeconds/requestTimeoutMs；用户 provider 另含 authorizationUriConfigured/redirectUriConfigured。绝不返回 clientId/clientSecret/URI 原文/token；不触发 OAuth、不调用 `toClients()/toProviders()`、不改配置或缓存；无表单/迁移/事件；无/错 admin key 401。`OAuthConfigurationControllerTest` 覆盖安全字段、关闭空列表、401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）；无 schema 迁移/事件。

## 62. 真实浏览器 Accessibility 树 smoke（已验证，v0.106）

`browser-host.html` 直接聊天组件完成回复后设 `window.__agentxA11yReady=true` 并等待 harness 的 `__agentxA11yContinue(ok)`；`browser-host.mjs` 看到 ready 后调用 CDP `Accessibility.enable`/`getFullAXTree`，断言 `region`/"Browser acceptance"、`log`、`status`、`textbox`/"Message"、`button`/"Send"、`button`/"New"，通过后继续 iframe smoke，最终输出追加 `axTreeSemantics=true`。用 `agentx-server-0.105.0-SNAPSHOT.jar`：Edge `run_ac4cb29fc9274377a0d76db09065c033`/`run_5b46071c469b4d65a737d5ce09be167c`/`run_dbdb12d012b44935846f314f225985f3`；Chrome `run_e04ac496b74c495a99e674f835333d49`/`run_68566fc350214d42835312de2a59d0b5`/`run_57ec3cd71f5a4b1e91fbbbc23d53ffd1`；均 `BROWSER SDK ACCEPTANCE PASSED` 且 `a11ySemantics=true`/`axTreeSemantics=true`。日志 `target/browser-acceptance-v0106-edge-ax.log`、`target/browser-acceptance-v0106-chrome-ax.log`。仍是 Edge/Chrome 自动 smoke，不是屏幕阅读器/键盘矩阵/WCAG/完整可访问性审计；不改产品/API，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**，Node 21。

## 63. OAuth token 缓存状态只读查询（已验证，v0.107）

admin-key-only `GET /v1/admin/oauth/token-cache`（不开放 CORS）返回 `{enabled,clientCount,cachedClientCount,clients:[{name,cached,expiresAt,refreshAt}]}`（按 name 排序）。`OAuthTokenService.runtimeStatus()` 在每个 ClientState 锁内读取缓存元数据，`cached=false` 时时间为 null；绝不返回 access token/credential/client secret；只读，不触发获取/刷新/撤销，不改缓存；无表/迁移/事件；无/错 admin key 401。`OAuthTokenServiceTest` 增加首次获取后 expiry/refreshAt 与 revoke 后 cached=false 断言；`OAuthTokenCacheControllerTest` 覆盖启用未缓存 client 元数据、禁用空显示与 401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）。

## 64. admin 数据库健康检查（已验证，v0.108）

admin-key-only `GET /v1/admin/health/database`（不开放 CORS）从注入 DataSource 取得连接并执行只读 `SELECT 1`（ResultSet.next && getInt(1)==1）；成功 200、任何 JDBC/Runtime 失败 503，返回 `DatabaseHealthView{reachable,checkedAt}`（Clock）；失败不返回驱动/异常/连接串/凭据。只读，无写操作/新表/迁移/事件；不替代进程健康检查、Prometheus 指标或 SLA 监控；无/错 admin key 401。`AdminDatabaseHealthControllerTest` 覆盖 H2 正常 200、down DataSource 503 + reachable=false、固定 Clock 的 checkedAt 与 401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）。

## 65. HTTP 连接器工具目录只读查询（已验证，v0.109）

admin-key-only `GET /v1/admin/connectors/http/catalog`（不开放 CORS）读 `agentx.connectors.http.enabled` 与可选 `HttpConnectorProperties`，返回 `HttpConnectorCatalogView{enabled,readToolNames,writeToolNames,readOpenApi:[{name,allowedOperationIds}],writeOpenApi:[...]}`；disabled 时各数组为空。只读名称/显式 operation allowlist，不返回 base URL/path/headers/credential/schema/scope，不触发导入/连接器、不改配置；无表/迁移/事件；无/错 admin key 401。`HttpConnectorCatalogControllerTest` 覆盖四类工具/源名与 allowlist、禁用空数组、401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）。

## 66. SIEM 调度配置只读查询（已验证，v0.110）

admin-key-only `GET /v1/admin/audit/siem/schedule`（不开放 CORS）从 Environment 读 enabled/schedule.enabled/interval-ms(60000)/max-rows(1000)/request-timeout-ms(5000) 与 URL/tenant/workspace/agent 是否配置，经 ObjectProvider<AuditSiemScheduler> 返回 schedulerPresent，形成 `AuditSiemScheduleView`；不返回 webhook URL/token 或 scope ID，不触发投递/修改调度；无表/迁移/事件；无/错 admin key 401。`AuditSiemRuntimeControllerTest` 增加显式属性/缺省值/401 断言。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）。

## 67. OAuth 用户连接聚合摘要（已验证，v0.111）

`OAuthUserConnectionStore.countByProvider()`（JDBC `GROUP BY provider ORDER BY provider`）只返回 `OAuthProviderConnectionCount{provider,connections}`；admin-key-only `GET /v1/admin/oauth/user-connections/summary`（不开放 CORS）读 authorization-code.enabled 与可选 store，返回 `OAuthUserConnectionSummaryView{enabled,totalConnections,providers:[{provider,connections}]}`，disabled 时 total 0/空数组并按 provider 排序。不含 principal/externalUserId/token/ciphertext/连接明细，不触发 OAuth/修改连接；无表/迁移/事件；无/错 admin key 401。`JdbcOAuthUserConnectionSummaryTest` 验证 H2 聚合（billing 1/crm 2）；`OAuthUserConnectionSummaryControllerTest` 验证 enabled 映射、禁用空、401。默认 **326 run / 322 pass / 4 skipped**；PostgreSQL 16 **326/326**（`-HostPort 55482`，容器已清理）。

## 68. iframe 高度通知（已验证，v0.112）

`agentx-frame.html` 在 `window.parent !== window` 时用 ResizeObserver 观察 `document.body`（初始+load 上报，高度取 `max(documentElement.scrollHeight, body.scrollHeight)`），高度变化时 `postMessage({type:'agentx-frame:resize',height}, '*')`；只含正整数高度，不含 token/内容，不自动调整父 iframe；父页面应校验 source/origin。`browser-host.html` 在 iframe 加载前监听并校验 `event.source`/`event.origin`/type，等待正高度，结果追加 `resizeReported=true`。用 `agentx-server-0.111.0-SNAPSHOT.jar`：Edge `run_63b4a450c88d43feb6ce127b4adbb1dc`/`run_c400d53f569244cfa36f2184776ce69e`/`run_6e7e8ff9034f4253b1baad47d7a119c3`；Chrome `run_e3fdcc04511d44838d6f7e0dd7ca4a2e`/`run_3d07c62a39304442b4bec2d3fa1609e7`/`run_398ea95951f54ffc9599cb154de77e18`；均 `BROWSER SDK ACCEPTANCE PASSED` + `resizeReported=true`。日志 `target/browser-acceptance-v0112-edge-resize.log`、`target/browser-acceptance-v0112-chrome-resize.log`。不改服务端/API/DB；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**，Node 21。

## 69. iframe host helper（已验证，v0.113）

新 `embed-sdk/agentx-frame-host.mjs` 导出 `attachAgentXFrame(iframe,{baseUrl,token,title?,sessionId?,theme?,frameUrl?})`：复用 parseFrameConfig 校验并只用校验值设置 fragment src（规范化 base-url，不增加额外字段），用 iframe.ownerDocument.defaultView 监听同 source/同 origin 的 `agentx-frame:resize`，仅正整数 height 应用到 `iframe.style.height`，返回 cleanup；无效配置不设置 src，缺 iframe/window 抛 TypeError，不自动重试/改 token/隐藏错误。新增 `iframe-host.test.mjs` 2 个 jsdom 测试（fragment/resize/cleanup/越权消息忽略、无效配置不设 src/缺 iframe），Node 总 **23**（SDK10/chat6/iframe-config4/iframe-host2）；日志 `target/node-iframe-host-v0113b.log` 等。不改服务端/API/DB；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 70. iframe host helper 浏览器验收（已验证，v0.114）

`browser-host.mjs` 静态资产加入 `/agentx-frame-host.mjs`；`browser-host.html` 导入 `attachAgentXFrame`，断言 helper 设置 `/agentx-frame.html` 且 title/session-id/theme 参数正确；等待 `iframe.style.height` 为正整数，同 source 但 foreign-origin 的 resize 不改变高度，完成后 cleanup 并移除 iframe，结果追加 `hostHelperResize=true`。用 `agentx-server-0.113.0-SNAPSHOT.jar` 双浏览器包装：Edge SDK `run_68389ea0b79a401099fead714d4c8882`/chat `run_e5868b56f5f3402abd00deac620711be`/iframe `run_9e0b3bfaee2041baa40b84ea49f46f7f`；Chrome SDK `run_bef5f4d115cf4e6599b2bab5c31fb5fa`/chat `run_ded6d019c519400aa500daf149556c8f`/iframe `run_971b94e88b244563955a957632ac3190`；均含 `resizeReported=true`、`hostHelperResize=true`。日志 `target/browser-acceptance-v0114-matrix.log` 及 `target/browser-acceptance-matrix-{edge,chrome}.log`。不改产品/服务端/API/DB；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**，Node 23。

## 71. iframe host helper 跨源 origin（已验证，v0.115）

`attachAgentXFrame` 新增可选 `frameOrigin`：必须为合法 http(s) origin 且与 `new URL(frameOrigin).origin` 完全相等（path/query/trailing slash 不接受），非法抛 `AgentXFrameConfigError` 且在设置 src 前失败；缺省仍为 `iframe.ownerDocument.defaultView.location.origin`。只接受同 `iframe.contentWindow` source 且 origin 等于期望 origin 的 `agentx-frame:resize` 正整数 height，设置 `iframe.style.height` 并返回 cleanup；无自动重试、token 行为不变。jsdom 的 `iframe-host.test.mjs` 原 2 个测试覆盖显式 `frameOrigin` 通过/错误 origin 忽略（Node 仍 **23**，日志 `target/node-iframe-host-v0115.log` 等）；无服务端/API/DB 改动，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**；v0.114 真实 Edge/Chrome 证据仍有效。

## 72. iframe TypeScript 类型声明（已验证，v0.116）

新增 `embed-sdk/agentx-frame-config.d.mts`（`AgentXFrameTheme`/`AgentXFrameConfig`/`parseFrameConfig`/`AgentXFrameConfigError`）与 `embed-sdk/agentx-frame-host.d.mts`（`AttachAgentXFrameOptions`/`attachAgentXFrame(iframe,options):()=>void`/重新导出错误），匹配 `.mjs` 同目录 NodeNext 解析。临时在 `target/tscheck-v0116` 安装 TypeScript 5.9.3（不提交）并运行 `tsc --noEmit --strict --target ES2022 --lib ES2022,DOM --module NodeNext --moduleResolution NodeNext --skipLibCheck target/tscheck-v0116/check.ts`，退出 0；`@ts-expect-error` 覆盖缺必填字段、非法 theme、frameOrigin 非字符串。仅类型声明，无运行时/服务端/API/DB 改动；Node 23 测试仍通过，Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 仍 **326/326**。

## 73. embed SDK NodeNext 类型声明兼容（已验证，v0.117）

`embed-sdk/agentx-embed.d.ts` 改名为 `agentx-embed.d.mts`（与 `agentx-embed.mjs` 同目录 NodeNext 匹配），修复导入主 SDK 时报 TS7016；内容、运行时、API、DB 不变。临时 TypeScript 5.9.3 对 `target/tscheck-v0116/check-embed.ts` 的 `AgentXEmbedClient` 构造与 `AgentXEmbedError` 导入运行 `tsc --noEmit --strict --target ES2022 --lib ES2022,DOM --module NodeNext --moduleResolution NodeNext --skipLibCheck` 退出 0；Node 23 测试仍通过；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**。

## 74. `<agentx-chat>` TypeScript 类型声明（已验证，v0.118）

新 `embed-sdk/agentx-chat.d.mts` 声明 `AGENTX_CHAT_TAG:'agentx-chat'`、`AgentXChatElement extends HTMLElement`（`observedAttributes`、`newSession():void`、`cancel():Promise<void>`、`sendMessage(text?:string):Promise<void>`）、`registerAgentXChat(target?):boolean` 与全局 `HTMLElementTagNameMap['agentx-chat']`；仅类型声明，无运行时/服务端/API/DB 改动。临时 TypeScript 5.9.3 对 `target/tscheck-v0116/check-chat.ts`（导入类型、创建 `agentx-chat` 元素、调用 send/cancel/newSession/register）运行 `tsc --noEmit --strict --target ES2022 --lib ES2022,DOM --module NodeNext --moduleResolution NodeNext --skipLibCheck` 退出 0。Node 23 测试仍通过；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**。

## 75. `<agentx-chat>` 类型化事件（已验证，v0.119）

`agentx-chat.d.mts` 新增 `AgentXRunStartedDetail{runId,sessionId}`、`AgentXChatErrorDetail{message,status,code}`、`AgentXChatEventMap`（`agentx-run-started`/`agentx-run-complete` 用 RunView、`agentx-run-terminal`/`agentx-event` 用 RunEvent、`agentx-approval-requested` 用 Record<string,unknown>、`agentx-error` 用 AgentXChatErrorDetail），为 `AgentXChatElement` 增加泛型 `addEventListener`/`removeEventListener` 重载并保留通用重载；仅类型声明，运行时/服务端/API/DB 不变。临时 TypeScript 5.9.3 对 `target/tscheck-v0116/check-chat.ts`（监听四类事件并读取 detail 字段）运行 strict NodeNext tsc：退出 0。Node 23 测试仍通过；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**。

## 76. 当前边界文档校正（已验证，v0.120）

只刷新 README“当前边界”旧陈述：真实 qwen-plus 在线与本地 MCP 验收已通过、成本汇总/对账/告警、审批理由与 v0.55 多人票数门槛、v0.65 SIEM 游标重置重放、v0.87/v0.88 MCP 手动/定时刷新、嵌入 SDK/Web Component/iframe 与类型声明、已有配额/限流/成本配额。保留真实未完成边界（完整 RBAC/策略编辑、审批人目录、顺序/条件审批、持久化挂起恢复、死信/逐条重放、跨浏览器/sandbox/CSP/完整可访问性、OIDC/SSO、计费、真实外部 MCP/业务验收）。无代码/API/DB/测试变更；Node 23/Maven **326 run / 322 pass / 4 skipped**/PostgreSQL 16 **326/326** 计数不变。

## 77. 管理员应用信息（已验证，v0.121）

admin-key-only `GET /v1/admin/info`（无 CORS、无/错 key 401）返回 `ApplicationInfoView{version,javaVersion,startedAt,uptimeSeconds,checkedAt}`：version 来自 class Package 的 Implementation-Version（空白→`unknown`），javaVersion 来自 `java.version`（缺省 `unknown`），startedAt 为控制器构造时 Clock，uptime=max(0, checkedAt-startedAt 秒)，checkedAt 为请求时 Clock；不返回 key/token/env/path/host/db/connector 配置，无写库/表/迁移/事件。`AdminApplicationInfoControllerTest` 1 个测试覆盖字段与 401；默认 Maven **326 run / 322 pass / 4 skipped**，Docker PostgreSQL 16 全量 **326/326**（`-HostPort 55495`，一次性容器已清理，日志 `target/postgres-acceptance-v0121.log`）；Node 23 测试不变。
真实 `agentx-server-0.121.0-SNAPSHOT.jar` + 临时 SQLite 启动探测返回 `{"version":"0.121.0-SNAPSHOT","javaVersion":"17.0.10","startedAt":"...","uptimeSeconds":1,"checkedAt":"..."}`；探测进程与临时 DB 已清理。

## 78. admin 全局工具调用审计聚合（已验证，v0.122）

admin-key-only `GET /v1/admin/audit/tool-calls/summary`（无 CORS、无/错 key 401）跨全部 tenant/workspace/agent 聚合工具生命周期计数。`ToolCallAuditService.summaryAll` 不依赖 Principal/角色，复用过滤校验；`from`/`to` 必填（`[from,to)`、最长 31 天），可按 `runId`/`externalUserId`/`toolName`/`eventType` 收窄。返回 `ToolCallAuditSummaryView` 计数与按 `totalEvents DESC, toolName ASC` 的 `tools[]`，不含事件行/用户标识/参数/结果/错误/模型文本；无写库/新表/迁移/事件。`AuditStore.summarizeAllToolCalls` 默认抛 UnsupportedOperationException，`JdbcAuditStore` 覆盖为无 scope 条件的只读聚合（复用 appendFilter；原 `summarizeToolCalls(scope)` 语义不变）。测试：`JdbcPersistenceTest.auditSummaryAggregatesWithinScopeAndHonoursTheSameFilters` 增加跨 tenant 全局断言，`AdminAuditSummaryControllerTest` 覆盖字段/过滤/缺窗口 400/401；默认 Maven **326 run / 322 pass / 4 skipped**，Docker PostgreSQL 16 全量 **326/326**（`-HostPort 55495`，一次性容器已清理，日志 `target/postgres-acceptance-v0122.log`）；Node 仍 **23** 测试。

## 79. Prometheus 应用版本信息（已验证，v0.123）

抽出包内 `ApplicationBuildInfo.version()`（`Package.getImplementationVersion()`，null/空白→`unknown`），`AdminApplicationInfoController` 与 `AdminMetricsController` 共用。`RuntimeMetricsPrometheus.render(snapshot, generatedAt, applicationVersion)` 新增 `# HELP/# TYPE agentx_app_info gauge` 和 `agentx_app_info{version="..."} 1`（使用既有 label 转义，位于 oauth_state_rows 后、generated_timestamp 前；旧两参重载保留默认 `unknown`）。admin key、无 CORS、no-store 不变；无新 DB 查询/表/迁移/事件。`RuntimeMetricsPrometheusTest` 校验 `0.123.0-SNAPSHOT` 样本。默认 Maven **326 run / 322 pass / 4 skipped**，Docker PostgreSQL 16 全量 **326/326**（`-HostPort 55495`，一次性容器已清理，日志 `target/postgres-acceptance-v0123.log`）；Node 仍 **23** 测试。

## 80. admin 聚合健康（已验证，v0.124）

admin-key-only `GET /v1/admin/health`（无 CORS、无/错 key 401）复用数据库 `SELECT 1` 探测并返回 `AdminHealthView{databaseReachable,version,checkedAt}`：可达 200、不可达 503；失败只返回 `databaseReachable=false`，不暴露驱动/异常/连接串/凭据；`version` 复用 `ApplicationBuildInfo.version()`，`checkedAt` 为 Clock。`AdminDatabaseHealthController.probe(DataSource)` 提为包内静态供原 `/v1/admin/health/database` 与新聚合端点共用；无写库/新表/迁移/事件，不替代数据库专用端点、进程存活或外部 SLA。`AdminHealthControllerTest` 1 个测试（H2 up/down、version/checkedAt、401）；默认 Maven **326 run / 322 pass / 4 skipped**，Docker PostgreSQL 16 全量 **326/326**（`-HostPort 55495`，一次性容器已清理，日志 `target/postgres-acceptance-v0124.log`）；Node 仍 **23** 测试。

## 81. Prometheus 版本指标接线测试（已验证，v0.125）

在 `AdminMetricsControllerTest.prometheusScrapeUsesTheSameAdminKeyAndRendersPointInTimeGauges` 增加断言：`agentx_app_info{version="<ApplicationBuildInfo.version()>"} 1\n` 出现在响应中，确认控制器实际把 manifest 版本传给渲染器。仅测试/文档变更，无生产代码/API/配置/DB 变化。默认 Maven **326 run / 322 pass / 4 skipped**，日志 `target/maven-test-v0125.log`；生产代码与 v0.124 相同，PostgreSQL 16 的 **326/326**（`-HostPort 55495`，日志 `target/postgres-acceptance-v0124.log`）仍适用；Node 仍 **23** 测试。

## 82. `<agentx-chat>` 输入法组合态 Enter 保护（已验证，v0.126）

`agentx-chat.mjs` 的 textarea keydown listener 开头 `if (event.isComposing || event.keyCode === 229) return;`：组合态不触发 Enter 发送、Escape 取消或 preventDefault；组合结束后 Enter 发送、Shift+Enter 换行、Escape 取消与 accessibility 语义不变。`agentx-chat.test.mjs` 第 7 个测试用 jsdom `KeyboardEvent({isComposing:true})` 断言不发送/不 preventDefault，随后普通 Enter 仍发送并 preventDefault；chat 7 个、Node 总 **24**（SDK10/chat7/iframe-config4/iframe-host2），日志 `target/node-chat-v0126.log`。仅前端组件/Node 测试无服务端/API/DB 变化；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.124 生产代码，`-HostPort 55495`）适用。

## 83. Prometheus 应用启动时间/uptime（已验证，v0.127）

`AdminMetricsController` 构造时捕获 `Clock.instant()` 作为 startedAt（包内四参构造器供确定性测试），调用四参 `RuntimeMetricsPrometheus.render(snapshot, now, version, startedAt)` 输出 `agentx_app_started_timestamp_seconds`（Unix 秒，3 位小数）与 `agentx_app_uptime_seconds`（`max(0, Duration.between(startedAt, generatedAt).getSeconds())`）。三参 render 保持只输出 app_info；仍 admin key/no CORS/no-store，无新 DB 查询/表/迁移/事件。`AdminMetricsControllerTest` 用 `startedAt=NOW-90s` 断言两指标和 uptime=90。默认 Maven **326 run / 322 pass / 4 skipped**（日志 `target/maven-test-v0127b.log`），Docker PostgreSQL 16 全量 **326/326**（`-HostPort 55495`，一次性容器已清理，日志 `target/postgres-acceptance-v0127.log`）；Node 仍 **23** 测试。

## 84. `<agentx-chat>` 错误气泡 role=alert（已验证，v0.128）

`AgentXChatElement._append(role,text)` 在 role==='error' 时调用 `setAttribute('role','alert')`；仍使用 textContent，不改变错误事件 `agentx-error`、状态 role=status、取消或审批语义。`agentx-chat.test.mjs` 429 安全错误测试断言 `.bubble.error` 的 role 为 alert；Node 仍 **23**（SDK10/chat7/iframe-config4/iframe-host2），日志 `target/node-chat-v0128.log`。仅前端组件/Node 测试，无服务端/API/DB 变化；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.127 生产代码，`-HostPort 55495`）适用。

## 85. admin 观测验收脚本（已验证，v0.129）

新增 `scripts/verify-admin-observability.ps1 -ServerJar <jar>`：读取 JAR manifest 的 Implementation-Version，随机 loopback 端口/临时 SQLite/随机 admin key 与 signing secret 启动真实 JAR，轮询 `/v1/admin/health` 并断言 databaseReachable=true；调用 `/v1/admin/info` 断言 version 等于 manifest、uptimeSeconds≥0、startedAt/checkedAt 存在；抓取 `/v1/admin/metrics/prometheus` 断言 app_info 版本、非负 uptime 与 start timestamp；无 admin key 的 `/v1/admin/health` 必须 401。输出安全摘要，不打印 admin key/signing secret/DB 路径，finally 停止 java 并清理临时 SQLite（含 shm/wal）；脚本不计 Maven 测试数。用 `agentx-server-0.128.0-SNAPSHOT.jar` 实跑：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.128.0-SNAPSHOT`、`databaseReachable=True`、`prometheusAppInfo=true`、`prometheusUptimeSeconds=1`，日志 `target/admin-observability-acceptance-v0129.log`。无 Java 测试变更：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（`-HostPort 55495`），Node **23**。

## 86. iframe host helper 高度上限（已验证，v0.130）

`attachAgentXFrame` 新增可选 `maxHeight`（正整数，默认 100000；0/负数/非整数在设置 src 前抛 `AgentXFrameConfigError`）。resize 消息仍须来源/origin/type/正整数 height 校验，通过后设置 `Math.min(height, maxHeight)px`；不改变消息协议、frame 内容或 cleanup。`agentx-frame-host.d.mts` 增加 `maxHeight?: number`。jsdom `iframe-host.test.mjs` 现有 2 个测试扩展：maxHeight=400 时 999→400，非法 maxHeight=0 不设置 src；Node 仍 **23**（SDK10/chat7/iframe-config4/iframe-host2），日志 `target/node-iframe-host-v0130.log`。仅前端 helper/测试/类型声明，无服务端/API/DB 变化；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（`-HostPort 55495`）适用。

## 87. `<agentx-chat>` 流式自动滚动（已验证，v0.131）

每个 `message.delta` 将 `event.text` 追加到 `assistant.textContent` 后设 `this._messages.scrollTop = this._messages.scrollHeight`；`run.completed` 用 `finalRun.reply` 替换文本后也执行一次；不改变事件顺序/文本安全渲染/状态/错误/取消/API。`agentx-chat.test.mjs` 首个测试用自定义 scrollHeight=500、scrollTop 存储，在每个 agentx-event 把 scrollTop 重置 0，最终断言 500；chat 7 个、Node 仍 **23**（SDK10/chat7/iframe-config4/iframe-host2），日志 `target/node-chat-v0131.log`。仅前端组件/Node 测试，无服务端/API/DB 变化；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（`-HostPort 55495`）适用。

## 88. admin 全局工具调用审计列表（已验证，v0.132）

admin-key-only `GET /v1/admin/audit/tool-calls`（无 CORS、无/错 key 401）跨全部 tenant/workspace/agent 返回 `ToolCallAuditView[]` 的 7 个安全字段（runId、externalUserId、toolCallId、toolName、eventType、sequence、occurredAt），不含参数/结果/错误/模型文本/审批细节。`limit` 默认 100、范围 1–500；`cursor` 用既有 `X-AgentX-Audit-Next-Cursor`（仅更多时出现）；filters `runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to` 可收窄，排序 `(occurredAt DESC, sequence DESC, runId DESC)`。
`AuditStore.findToolCallsAll` 默认抛 UnsupportedOperationException，`JdbcAuditStore` 覆盖为无 scope 查询并与 scoped 查询共用 `readPage` keyset/toolName 后置筛选。`ToolCallAuditService.pageAll` 不依赖 Principal，复用过滤/limit/cursor 校验。旧 auditor scoped 接口与 v0.122 admin summary 语义不变；无新表/迁移/事件。测试扩展 `JdbcPersistenceTest`（全局 8 行、limit=3 后 5 行）与 `AdminAuditSummaryControllerTest`（字段/limit+1/Next-Cursor/limit=0 400）；Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0132.log`），Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0132.log`）；Node 仍 **23**。

## 89. admin 全局工具调用审计导出（已验证，v0.133）

admin-key-only `GET /v1/admin/audit/tool-calls/export`（无 CORS、无/错 key 401）复用全局 list 的 `runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to`/`cursor` 过滤和 keyset；`format` 缺省 csv 或 jsonl，`maxRows` 默认 1000、范围 1–5000，`limit` 无效；复用 `AuditExportFormat`/`AuditExportWriter`，只输出 7 个安全字段，CSV 公式中和/RFC4180，JSONL 等价；响应附件（`agentx-tool-call-audit.csv/jsonl`）、`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`，有更多时只经 `X-AgentX-Audit-Next-Cursor` 分页。`ToolCallAuditService.exportAll` 复用 `validateSummaryFilter`/`decodeCursor`/`readAll`；`AdminAuditSummaryController` 注入 `ObjectMapper` 供 JSONL writer。旧 auditor scoped export/list/summary 不变；无新表/迁移/事件。`AdminAuditSummaryControllerTest` 扩展 CSV 内容/附件/no-store/nosniff/Next-Cursor/maxRows=2 取前两行断言；Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0133.log`），Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0133.log`）；Node 仍 **23**。

## 90. 拥有者会话重命名（已验证，v0.134）

`POST /v1/sessions/{sessionId}/rename`（embed bearer，既有 POST CORS）body `RenameSessionRequest{title}`；`SessionService.requireOwned` 先按 token 四字段校验，未知/他人/其他 scope 统一 404。title 非 null、trim 后非空且 ≤200（否则 400）；只更新 title 与 `updatedAt=clock.instant()`，保留 context/createdAt/所有权；同标题幂等返回不改 updatedAt；updatedAt 变化影响既有会话列表排序。`SessionRepository.updateTitle` 新增：InMemory 用 computeIfPresent 保留其他字段，JDBC 执行 `UPDATE agentx_session SET title=?,updated_at=? WHERE session_id=?` 并回读；缺失抛 IllegalStateException。无 schema/迁移/事件，创建时空白默认“新会话”语义不变；SDK 方法尚未加入。
测试扩展 `SessionServiceTest`（trim/空白/超长/他人 404/updatedAt 与列表重排）、`JdbcSessionRepositoryListTest`（更新/回读/缺失抛错）、`PlatformApiTest`（HTTP 200/title 持久/空白 400/Bob 404），未新增测试方法。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0134.log`），Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0134.log`）；Node 仍 **23**。

## 91. 嵌入 SDK `renameSession`（已验证，v0.135）

`AgentXEmbedClient.renameSession(sessionId, title)` 只 `POST /v1/sessions/{encodeURIComponent(sessionId)}/rename`，发送 caller embed bearer 与原样 `{title}`，返回 `SessionView`；不 trim/截断/绕过服务端标题校验，不发送 admin key、不缓存 token。`agentx-embed.d.mts` 增加 `renameSession(sessionId: string, title: string): Promise<SessionView>`；`agentx-embed.test.mjs` 首个 SDK 测试扩展断言 POST/路径/bearer/Content-Type/JSON body 与返回。全部 Node **23/23**（SDK10/chat7/iframe-config4/iframe-host2，日志 `target/node-v0135-*.log`），临时 TypeScript strict NodeNext check 退出 0。无服务端/API/DB 改动；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.134 生产代码，端口 55495）适用。

## 92. `<agentx-chat>.renameSession`（已验证，v0.136）

组件方法 `renameSession(title): Promise<SessionView>`：取 `_sessionId`，为空则回退 trim 的 `session-id` 属性；无会话 reject `Error('No active session')`。有会话则 `_ensureClient().renameSession(sessionId,title)`，返回 `SessionView` 并保留返回 `sessionId`；不 trim/不改服务端标题/所有权约束，不派发 `agentx-error`（调用方 promise 处理）。`agentx-chat.d.mts` 导入 `SessionView` 并声明方法；`agentx-chat.test.mjs` 首测在 submit 前断言无会话 reject，完成后断言用 `sess_chat` POST rename、Bearer、body `{title:'  New title  '}` 原样转发及返回 title；全部 Node **23/23**（SDK10/chat7/config4/host2，`target/node-v0136-*.log`），TypeScript strict NodeNext check 退出 0。无服务端/API/DB 改动；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.134 生产代码，端口 55495）适用。

## 93. 真实浏览器会话重命名 smoke（已验证，v0.137）

`embed-sdk/acceptance/browser-host.html` 扩展既有真实浏览器流程：SDK 在 `listSessions` 后调用 `client.renameSession(session.sessionId,'  browser sdk renamed  ')`，断言返回 trim 后的标题并以 `client.getSession` 读回持久化标题；聊天组件首轮完成后调用 `chat.renameSession('  browser chat renamed  ')`，断言返回的 sessionId 与标题并用 SDK `getSession` 读回。输出增加 `sdkRenamed=true`、`chatRenamed=true`，仍只走公开 embed API、临时 SQLite/随机 loopback/临时浏览器 profile，finally 清理；无服务端/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.136.0-SNAPSHOT.jar` 实跑：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_c5c6a527904240c797c0a75f2ecab538`、`chatRun=run_c38af604bb4948c685aadee12367ebe0`、`iframeRun=run_6578d4ac4a4e4bdd8166dce7674a83ba`，`sdkRenamed=true`、`chatRenamed=true`、`a11ySemantics=true`、`axTreeSemantics=true`、`resizeReported=true`、`hostHelperResize=true`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0137.log`。无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**、PostgreSQL 16 **326/326**（v0.134 生产代码），Node 仍 **23**。

## 94. Prometheus JVM heap 指标（已验证，v0.138）

四参 `RuntimeMetricsPrometheus.render(..., Instant startedAt)` 在 startedAt 非空的应用信息分支内读取 `Runtime`，输出 `agentx_jvm_heap_used_bytes`（`max(0,totalMemory()-freeMemory)`）与 `agentx_jvm_heap_max_bytes`（`max(0,maxMemory)`）两个非负整数字节 gauge；三参 render 不输出这两行（保持原快照渲染兼容）。仍复用 admin key/no-store/-CORS，无新 DB 查询/表/迁移/事件。`AdminMetricsControllerTest` 用正则断言两行存在、used 非负整数与 max>0。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0138.log`），Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0138.log`）；Node 仍 **23**。

## 95. admin 观测脚本补 heap/响应头验收（已验证，v0.139）

`scripts/verify-admin-observability.ps1` 的 Prometheus 抓取现在保存响应对象，断言 Content-Type 以 `text/plain` 开头、Cache-Control 含 `no-store`、`agentx_jvm_heap_used_bytes` 为非负整数、`agentx_jvm_heap_max_bytes` 为正整数；输出新增 `prometheusJvmHeap=true` 与 `prometheusCacheControl=no-store`，仍不打印 admin key/signing secret/临时 DB 路径，finally 停止服务并删除临时 SQLite。脚本不计 Maven 测试数，无 Java/Node/生产代码改动。
`./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.138.0-SNAPSHOT.jar` 实跑：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.138.0-SNAPSHOT`、`databaseReachable=True`、`prometheusAppInfo=true`、`prometheusUptimeSeconds=1`、`prometheusJvmHeap=true`、`prometheusCacheControl=no-store`，日志 `target/admin-observability-acceptance-v0139.log`。默认 Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.138 生产代码，端口 55495），Node 仍 **23**。

## 96. Prometheus JVM 线程与类加载指标（已验证，v0.140）

四参 `RuntimeMetricsPrometheus.render(..., Instant startedAt)` 的 startedAt 非空分支通过 `ManagementFactory.getThreadMXBean()` 输出 `agentx_jvm_threads_live`（getThreadCount）与 `agentx_jvm_threads_peak`（getPeakThreadCount），通过 `ClassLoadingMXBean` 输出 `agentx_jvm_classes_loaded`（getLoadedClassCount）；均正整数 gauge。三参 render 不输出这些 JVM 指标；仍 admin key/no-store/无 CORS，无新 DB 查询/表/迁移/事件。`AdminMetricsControllerTest` 增加三项正整数正则断言。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0140.log`），Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0140.log`）；Node 仍 **23**。

## 97. admin 观测脚本补线程/类加载验收（已验证，v0.141）

`scripts/verify-admin-observability.ps1` 在既有 heap/cache/content-type 检查后，增加 `agentx_jvm_threads_live`、`agentx_jvm_threads_peak`、`agentx_jvm_classes_loaded` 均须匹配正整数 `[1-9]\d*` 的断言；输出新增 `prometheusJvmThreads=true` 与 `prometheusJvmClasses=true`，仍只输出安全摘要并在 finally 停止服务/清理临时 SQLite。脚本不计 Maven 测试数，无 Java/Node/生产代码改动。
`./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.140.0-SNAPSHOT.jar` 实跑：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.140.0-SNAPSHOT`、`databaseReachable=True`、`prometheusAppInfo=true`、`prometheusUptimeSeconds=1`、`prometheusJvmHeap=true`、`prometheusJvmThreads=true`、`prometheusJvmClasses=true`、`prometheusCacheControl=no-store`，日志 `target/admin-observability-acceptance-v0141.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.140 生产代码，端口 55495），Node 仍 **23**。

## 98. admin 观测脚本补全局审计端点验收（已验证，v0.142）

`scripts/verify-admin-observability.ps1` 在 Prometheus 检查后使用 admin header 请求：`GET /v1/admin/audit/tool-calls` 断言 body trim 为 `[]`；以当前 UTC `[-1h,+1h)` 窗口请求 `/summary` 断言 `totalEvents=0`；请求 `/export?format=csv&from=...&to=...` 断言 Content-Type 以 `text/csv` 开头且内容以安全 CSV 头 `runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt` 开头。输出新增 `adminAuditListed=true`、`adminAuditSummarized=true`、`adminAuditExported=true`，仍只安全摘要/finally 清理；脚本不计 Maven 测试数，无 Java/Node/生产代码改动。
`./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.141.0-SNAPSHOT.jar` 实跑 `ADMIN OBSERVABILITY ACCEPTANCE PASSED`、version=0.141.0-SNAPSHOT、上述三个 adminAudit flags=true，日志 `target/admin-observability-acceptance-v0142.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.140 生产代码，端口 55495），Node 仍 **23**。

## 99. 真实浏览器 IME 组合态 Enter 验收（已验证，v0.143）

`embed-sdk/acceptance/browser-host.html` 在聊天首次发送前设置 textarea 文本并派发 `KeyboardEvent('keydown',{key:'Enter',code:'Enter',bubbles:true,cancelable:true,isComposing:true})`；等一个 tick 后断言 `defaultPrevented=false`、textarea 值保留、无 `.bubble.user`、`.chat` 的 `aria-busy=false`，然后清空继续原发送流程。报告新增 `imeEnterGuarded=true`。该检查只使用公开 DOM/embed API，合成事件不等同真实输入法端到端；不改服务端或组件行为。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.142.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_77dbe0434d3a4fb8b5c3abe3a15ea00a`、`chatRun=run_7d43ce843a464561b81844930dc337c2`、`iframeRun=run_4f2a38679f1148349008ae31cfcd1918`，`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`、`a11ySemantics=true`、`hostHelperResize=true`、`theme=#111827`，日志 `target/browser-acceptance-v0143.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.140 生产代码，端口 55495），Node **23**。

## 100. Prometheus JVM GC 指标（已验证，v0.144）

四参 `RuntimeMetricsPrometheus.render(..., Instant startedAt)` 的 startedAt 非空分支遍历 `ManagementFactory.getGarbageCollectorMXBeans()`，对每个 bean 的 `getCollectionCount()`/`getCollectionTime()` 把负值按 0 后求和，输出 `agentx_jvm_gc_collections_total`（整数 counter）与 `agentx_jvm_gc_collection_seconds_total`（`BigDecimal.valueOf(totalMillis,3)` 的 3 位小数秒 counter）。三参 render 不输出这些 JVM 指标；仍 admin key/no-store/无 CORS，无新 DB 查询/表/迁移/事件。`AdminMetricsControllerTest` 增加两项 regex 断言。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0144.log`），Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0144.log`）；Node 仍 **23**。

## 101. admin 全局审计时间线 hour/day 桶（已验证，v0.145）

admin-key-only `GET /v1/admin/audit/tool-calls/timeline`（无 CORS、无/错 key 401）：`bucket` 缺省 `hour`、只允许 `hour`/`day`（其它 400）；过滤 `runId`/`externalUserId`/`toolName`/`eventType` 与 summary 相同，`from`/`to` 必填且 `[from,to)` ≤31 天。`ToolCallAuditService.timelineAll` 复用 `validateSummaryFilter`/`requireSummaryWindow` 与 `AuditStore.findToolCallsAll` 的 500 行 keyset 分页，按 `floor(epochMillis/bucketMillis)` UTC 对齐桶用 `ToolCallAuditSummaryAccumulator` 聚合；只返回有事件的桶且 bucketStart 升序。新 `ToolCallAuditBucket`/`ToolCallAuditTimeline` 与 `ToolCallAuditBucketView`/`ToolCallAuditTimelineView`，`ApiViews` 映射；每个桶的 `summary` 仍仅计数/工具名，无事件行/参数/结果/错误/模型文本；无新表/迁移/事件，scoped auditor 接口与 summary/list/export 语义不变。
`AdminAuditSummaryControllerTest` 扩展现有 stub 验证单小时桶的 total/start/complete/fail=3/1/1/1 及非法 bucket 400；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0145.log`），Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0145.log`）；Node 仍 **23**。

## 102. 审计时间线多桶分页测试（已验证，v0.146）

`ToolCallAuditServiceTest.summaryDefaultStoreImplementationReadsEveryPageWithoutDuplicates` 改为匿名 `AuditStore` 同时实现 `findToolCalls`/`findToolCallsAll`：第一页 500 条 `lookup_customer` started 事件在 08:00–08:08，第二页 1 条 `create_note` completed 在 09:00（测试窗口扩为 `[NOW-1s,NOW+7200s)`）。保留原 summary 断言后，`timelineAll(...,"hour")` 断言读取次数 2→4、两个 bucketStart 为 NOW/NOW+3600、第一桶 total/started=500/500、第二桶 total/completed=1/1；`bucket="minute"` 返回 400 且不增加 store reads。仅测试/文档，无生产行为/API/DB 变化；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0146.log`），PostgreSQL 16 **326/326**（v0.145 生产代码，端口 55495）适用；Node 仍 **23**。

## 103. admin 观测脚本补时间线验收（已验证，v0.147）

`scripts/verify-admin-observability.ps1` 在 list/summary/export 检查后，以同一当前 UTC `[-1h,+1h)` 窗口请求 `GET /v1/admin/audit/tool-calls/timeline?bucket=hour&...`，断言 `bucket=hour`、`from`/`to` 非空、`buckets` 为空数组，并输出 `adminAuditTimeline=true`。仍只安全摘要，finally 停止服务/清理临时 SQLite；脚本不计 Maven 测试数，无 Java/Node/生产代码改动。
`./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.146.0-SNAPSHOT.jar` 实跑 `ADMIN OBSERVABILITY ACCEPTANCE PASSED`、version=0.146.0-SNAPSHOT、`adminAuditTimeline=true`（以及 adminAuditListed/Summarized/Exported=true），日志 `target/admin-observability-acceptance-v0147.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.145 生产代码，端口 55495），Node 仍 **23**。

## 104. 会话 run 列表 status 过滤（已验证，v0.148）

`GET /v1/sessions/{sessionId}/runs` 新增可选 `status=queued|running|succeeded|failed|cancelled`（strip+uppercase 解析 RunStatus，非法 400 `invalid_request`）；先校验 session 所有权以及 limit/cursor，再通过 RunStore 在原 keyset/limit 前做状态过滤，next cursor 只在该过滤序列内续页。`RunStore` 新增五参默认 `listBySession(..., RunStatus status)`（null 委托旧四参，否则 UnsupportedOperationException）；`InMemoryRunStore` 过滤 status，`JdbcRunStore` 用参数化 `AND status = ?` 并共用 before keyset与 LIMIT。旧四参 `RunService.listRuns`/`RunStore.listBySession` 保留。`RunController` 接 `status`；SDK `listRuns(...,{status})` 仅在非 undefined/null 时发送 query，`.d.mts` 使用 `RunView['status']`。
测试扩展 `RunServiceTest`（SUCCEEDED/FAILED 与非法 status）、`JdbcRunStoreListBySessionTest`（用 markRunning+succeed/fail 种子验证状态过滤）、`agentx-embed.test.mjs` listRuns query 顺序；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0148c.log`），Node **23/23**，tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55495`，一次性容器已清理，`target/postgres-acceptance-v0148.log`）。无 schema/迁移/事件。

## 105. 真实浏览器 run status 过滤验收（已验证，v0.149）

`embed-sdk/acceptance/browser-host.html` 在 SDK 成功 run 后新增 `client.listRuns(session.sessionId,{limit:50,status:'succeeded'})`，断言包含本次 run 且所有 item.status 都为 succeeded；再请求 `status:'failed'` 断言返回空数组；报告新增 `runsStatusFiltered=true`。仍只走公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无服务端/生产代码/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.148.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_8cab7db4ca0c4ad29791e2077252f727`、`chatRun=run_b3713912260644b08eab7850ae6e60d7`、`iframeRun=run_db78265f371a4d9da92e8b44d0c74c7a`，`sessionsListed=true`、`runsListed=true`、`runsStatusFiltered=true`、`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`、`a11ySemantics=true`、`hostHelperResize=true`、`theme=#111827`，日志 `target/browser-acceptance-v0149.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55495），Node 仍 **23**。

## 106. run status 过滤分页测试（已验证，v0.150）

仅扩展测试：`RunServiceTest.listRunsUsesOwnedSessionAndKeysetPagination` 在原未过滤断言后追加 succeeded `run_e`（base+10s），断言 `status=succeeded limit=10` 为 `[run_e,run_b]`，再以 limit=1 调用两次：首页 `[run_e]` + 非空 cursor，第二页 `[run_b]` + 空 cursor。`JdbcRunStoreListBySessionTest` 在过滤断言后追加 succeeded `run_e`（base+4s），用五参 `listBySession(...,RunStatus.SUCCEEDED)` limit=1 验证同样 run_e→run_b。无生产/API/DB 变化；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0150.log`），PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55495）适用，Node 仍 **23**。

## 107. admin 观测脚本补 GC 指标验收（已验证，v0.151）

`scripts/verify-admin-observability.ps1` 在 classes loaded 检查后新增两个正则断言：`(?m)^agentx_jvm_gc_collections_total \d+$` 与 `(?m)^agentx_jvm_gc_collection_seconds_total \d+\.\d{3}$`，并输出 `prometheusJvmGc=true`。仍只输出安全摘要/finally 清理；脚本不计 Maven 测试，无 Java/Node/生产代码改动。
`./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.150.0-SNAPSHOT.jar` 实跑 `ADMIN OBSERVABILITY ACCEPTANCE PASSED`、version=0.150.0-SNAPSHOT、`prometheusJvmGc=true`，日志 `target/admin-observability-acceptance-v0151.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55495），Node 仍 **23**。

## 108. 审计时间线 day 桶测试（已验证，v0.152）

仅扩展 `ToolCallAuditServiceTest.summaryDefaultStoreImplementationReadsEveryPageWithoutDuplicates`：同一 500+1 跨页事件在 hour 断言后调用 `timelineAll(...,"day")`，断言 store reads 4→6、返回 1 个 UTC 日桶、bucketStart=`2026-12-24T00:00:00Z`、summary total/started/completed=501/500/1；随后非法 bucket 不读 store 的 reads 断言更新为 6。无生产/API/DB 变化；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0152.log`），PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55495）适用，Node 仍 **23**。

## 109. PostgreSQL 备份恢复演练重验（已验证，v0.153）

运行 `./scripts/verify-postgres-backup-restore.ps1 -HostPort 55496 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`：先对当前生产代码执行完整 PostgreSQL 16 验收（**326/326**），再 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore`，恢复后 `schema version after restore=12`，13 张 AgentX 表行数逐表一致：schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、tool_approval=0、quota_window=0、cost_window=0、oauth_authorization_state=0、oauth_user_connection=0、audit_siem_cursor=0、tool_approval_vote=0、schema_migration_history=12。最终 `POSTGRES BACKUP/RESTORE DRILL PASSED`，日志 `target/postgres-backup-restore-v0153.log`；脚本 finally 清理一次性容器并恢复 `MAVEN_ARGS`。不增 JUnit 计数、不改生产代码/迁移；仅恢复演练，不是 PITR/生产定时备份/down migration/零停机迁移。

## 110. 运行事件 after 增量查询（已验证，v0.154）

`GET /v1/runs/{runId}/events` 新增可选 `after=<sequence>`：Controller 为 null 时调用原 `runs.events`，非空时调用既有 `runs.eventsAfter`；只返回 sequence 严格大于 after 的公共 `RunEvent[]`（按 sequence），省略返回全部，负数沿用存储校验 400 `invalid_request`；run owner/404 与事件字段/权限不变，无新表/迁移/事件。SDK `listEvents(runId,{after}={})` 仅 after 非 undefined/null 时以 URLSearchParams 附加 query，省略保持无 query 路径，`.d.mts` 同步。
测试：`RunServiceTest.eventsAfterReturnsOnlyTheTail` 增加负数 INVALID_REQUEST 断言；SDK 的 `streamRun` 测试（现名 `streamRun parses chunk-split SSE data and listEvents resumes with after`）同本地 server 验证 `/v1/runs/run_1/events` 与 `/v1/runs/run_1/events?after=2`、Bearer；Node 测试方法数仍 23。Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0154.log`），tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55497`，一次性容器已清理，`target/postgres-acceptance-v0154.log`）。

## 111. 真实浏览器 events after 验收（已验证，v0.155）

`embed-sdk/acceptance/browser-host.html` 在成功 run 的 listEvents 后新增 `client.listEvents(started.runId,{after:lastSequence-1})`，断言长度 1、元素 sequence=lastSequence/type=run.completed；随后 `after:lastSequence` 断言空数组；报告新增 `eventsAfterFiltered=true`。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产代码/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.154.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_06c225663a26448791f0c7645cb71bcc`、`chatRun=run_b4c53e62451d413daa0bd30db39fb027`、`iframeRun=run_d3a7092cc8b2431fa5374a00cda27745`，`lastSequence=7`、`eventsAfterFiltered=true`、`runsListed=true`、`runsStatusFiltered=true`、`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`、`theme=#111827`，日志 `target/browser-acceptance-v0155.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55497），Node 仍 **23**。

## 112. admin 观测脚本补时间线非法桶验收（已验证，v0.156）

`scripts/verify-admin-observability.ps1` 在合法 timeline 空桶断言后，以相同 admin header 与 UTC 时间窗请求 `timeline?bucket=minute`，捕获 HTTP 状态并断言 400，输出 `adminAuditTimelineInvalidRejected=true`。仍只安全摘要/finally 清理；无 Java/Node/生产代码改动，脚本不计 Maven 测试。
`./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.155.0-SNAPSHOT.jar` 实跑 `ADMIN OBSERVABILITY ACCEPTANCE PASSED`、version=0.155.0-SNAPSHOT、`adminAuditTimelineInvalidRejected=true`（及 adminAuditTimeline/Listed/Summarized/Exported、prometheusJvmGc=true），日志 `target/admin-observability-acceptance-v0156.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55497）适用，Node 仍 **23**。

## 113. 会话列表 title 子串过滤（已验证，v0.157）

`GET /v1/sessions` 新增可选 `title`：`SessionService.list(..., String requestedTitle)` 保留旧三参重载；title 为 null 无过滤，否则 strip 后必须 1..100 字符（空白/超长 400 `invalid_request`），转 Locale.ROOT 小写传入 repository。`SessionRepository` 新增八参 `listOwned(..., int limit, String titleContains)` 默认重载，`InMemorySessionRepository` 用 lower-case contains，`JdbcSessionRepository` 用参数化 `AND LOWER(title) LIKE ? ESCAPE '!'` 并把 `!`,`%`,`_` 转义为字面，过滤在 before keyset/LIMIT 之前；四字段 owner scope 不变，cursor 只在过滤序列续页。`SessionController` 接 title；SDK `listSessions({limit?,cursor?,title?})` 仅 title 非 undefined/null 时加 query，`.d.mts` 同步。非 ASCII 大小写语义依赖 DB LOWER。
测试扩展 `SessionServiceTest`、`JdbcSessionRepositoryListTest`（大小写/trim、过滤序列 cursor、`%` 字面、空白/101字符 400）与 SDK listSessions query 顺序/编码；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0157.log`），Node **23/23**，tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55498`，一次性容器已清理，`target/postgres-acceptance-v0157.log`）。无 schema/迁移/事件。

## 114. 真实浏览器会话 title 过滤验收（已验证，v0.158）

`embed-sdk/acceptance/browser-host.html` 在基础 listSessions 后调用 `listSessions({limit:50,title:'SDK ACCEPTANCE'})`，断言含本次 sessionId 且所有返回标题 lowercase 包含 `sdk acceptance`；再调用 `title:'no-such-browser-session-title'` 断言空数组；报告新增 `sessionsTitleFiltered=true`。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.157.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_db40d50111e8449b90ed4bdadb505aea`、`chatRun=run_ba39fc390c7e4865ba1390d6fa277ff2`、`iframeRun=run_b970f8210ffc4c899730278c9f93934e`，`eventsAfterFiltered=true`、`sessionsListed=true`、`sessionsTitleFiltered=true`、`runsListed=true`、`runsStatusFiltered=true`、`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0158.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55498），Node 仍 **23**。

## 115. JDBC 会话 title 过滤游标测试（已验证，v0.159）

仅扩展 `JdbcSessionRepositoryListTest`：`title=report` 得到 `[sess_b,sess_a]` 后，以第一页最后一条 sess_b 的 updatedAt/sessionId 作 before keyset，再次传 title=report，断言下一页只有 sess_a。随后追加 sess_f（标题 `100%_! literal`）与 sess_g（`other bang!`），断言 `title=%_!` 与 `title=%` 都只返回 sess_f，证明 `ESCAPE '!'` 下 `%`/`_`/`!` 按字面而非通配。无生产/API/DB 变化；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0159b.log`），PostgreSQL 16 **326/326**（v0.157 生产代码，端口 55498）适用，Node 仍 **23**。

## 116. 真实浏览器空白 title 过滤验收（已验证，v0.160）

`embed-sdk/acceptance/browser-host.html` 在合法 title 过滤后调用 `client.listSessions({limit:50,title:'   '})`，捕获 error 的 status/code 并断言 `400`/`invalid_request`；报告新增 `sessionsTitleInvalidRejected=true`。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.159.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_9b0a18d0a4ea4bd59571c786b58ce858`、`chatRun=run_6dc54dffaff2405d8712c153a3c7d6cd`、`iframeRun=run_b616a5f445e9423a8dca39bdcad460b9`，`sessionsTitleFiltered=true`、`sessionsTitleInvalidRejected=true`、`eventsAfterFiltered=true`、`runsStatusFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0160.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.157 生产代码，端口 55498），Node 仍 **23**。

## 117. 审批列表 status 过滤（已验证，v0.161）

`GET /v1/runs/{runId}/approvals` 新增可选 `status=pending|approved|rejected|cancelled|expired|executed|failed`（strip+uppercase 解析，大小写不敏感，非法 400 `invalid_request`）。`ToolApprovalService` 新增 `list(runId,status)` 与 `list(actor,runId,status)`，旧重载委托 null；先 `requireViewableRun` 授权，再执行原 list 在非 RUNNING run 上的 PENDING→CANCELLED 归一化，然后按精确状态过滤；返回同一 `ToolApproval`/`ToolApprovalView` 字段、顺序与参数保密。`ApprovalController` 接 status；SDK `listApprovals(runId,{status})` 仅在非 undefined/null 时加 `status` query，`.d.mts` 用小写七状态字面量联合。
测试扩展 `ToolApprovalServiceTest` 首个流程（EXECUTED 后 executed 过滤返回该审批、PENDING 空、bogus INVALID_REQUEST）与 SDK 现有 approvals 测试（`?status=pending`）；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0161b.log`），Node **23/23**、tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55499`，一次性容器已清理，`target/postgres-acceptance-v0161.log`）。无 schema/迁移/事件。

## 118. 真实浏览器审批 status 过滤验收（已验证，v0.162）

`embed-sdk/acceptance/browser-host.html` 在成功 Echo run 后调用 `listApprovals(runId)` 与 `listApprovals(runId,{status:'pending'})`，断言均为空数组；再调用 `status:'bogus'`，捕获 error.status/code 断言 400/`invalid_request`；报告新增 `approvalStatusFiltered=true`。只验证空审批与非法状态，不把 Echo 当真实写工具审批；有数据的状态过滤由 JDBC 测试覆盖。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.161.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_e518a2ad67a94501b577869d7f7cccc5`、`chatRun=run_1c34550a5ae841f7bd67298f09f119da`、`iframeRun=run_eec223803a49484d9b9d199c892e6947`，`approvalStatusFiltered=true`、`eventsAfterFiltered=true`、`sessionsTitleFiltered=true`、`sessionsTitleInvalidRejected=true`、`runsStatusFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0162.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499），Node 仍 **23**。

## 119. README 审计边界同步 admin 时间线（v0.163，仅文档）

更新 README“当前边界”的审计 bullet：补充 v0.132/v0.133 admin-key-only 全局列表与导出、v0.122 全局聚合、v0.145 admin 全局 UTC hour/day 时间线（仅计数/工具名），把仍缺的能力改为通用审计平台、保留期配置、任意自定义时间桶/跨 scope 下钻聚合、死信队列或逐条重放。无生产/API/DB/测试变更；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499），Node 仍 **23**。

## 120. API 审计边界同步 admin 时间线（v0.164，仅文档）

`architecture/API.md` 错误语义后的审计边界段更新：明确 scoped auditor 查询仍无保留期配置、后台导出任务、时间分桶或客户端自选排序；admin-key-only 视图另有 v0.132/v0.133 跨 scope 列表与同步导出、v0.122 全局聚合、v0.145 UTC hour/day 时间线（仅计数/工具名、窗口≤31 天）；保留现有 toolName/SIEM/V9 语义。无生产/API/DB/测试变更；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499），Node 仍 **23**。

## 121. PostgreSQL 备份恢复演练再次重验（已验证，v0.165）

运行 `./scripts/verify-postgres-backup-restore.ps1 -HostPort 55500 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`：当前生产代码 PostgreSQL 16 全量验收 **326/326** 后，同容器 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore`；恢复后 `schema version after restore=12`，13 张 AgentX 表行数一致（schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、tool_approval/quota_window/cost_window/oauth_authorization_state/oauth_user_connection/audit_siem_cursor/tool_approval_vote=0、schema_migration_history=12），最终 `POSTGRES BACKUP/RESTORE DRILL PASSED`，日志 `target/postgres-backup-restore-v0165.log`；一次性容器 finally 清理并恢复 `MAVEN_ARGS`。不增 JUnit 计数、不改生产代码/迁移；仅恢复演练，不是 PITR/生产定时备份/down migration/零停机迁移。

## 122. Node 第二宿主 SDK 验收重跑（已验证，v0.166）

构建 `agentx-server-0.165.0-SNAPSHOT.jar` 后运行 `./scripts/verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.165.0-SNAPSHOT.jar`：脚本启动临时 Echo 服务/SQLite/loopback，Node 宿主以 admin API 签发短时 embed token 后仅用 `AgentXEmbedClient` 完成 createSession→startRun→streamRun(SSE)→waitForRun→listEvents，finally 清理。输出 `session=sess_52cca5e8f1ee4aed8cb5a9ec87ebb2c8`、`run=run_76bb4511601849b5aec76436302e07e0`、`terminal=run.completed`、events 含 queued/started/4 deltas/completed、`lastSequence=7`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`，日志 `target/embed-sdk-acceptance-v0166.log`。无生产/测试改动；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499），Node 仍 **23**。

## 123. 审批列表 toolName 过滤（已验证，v0.167）

`GET /v1/runs/{runId}/approvals` 新增可选 `toolName`：trim 后必须 1–128 字符，否则 400 `invalid_request`；与 `status` 组合 AND。`ToolApprovalService` 新增四参 `list(runId,status,toolName)` 与五参 `list(actor,runId,status,toolName)`，旧重载委托；先 `requireViewableRun`，再既有非 RUNNING PENDING→CANCELLED 归一化，再按精确 status/toolName 过滤；仍返回同一 `ToolApproval`/`ToolApprovalView[]` 字段、顺序和参数保密。`ApprovalController` 接 `toolName`；SDK `listApprovals(runId,{status,toolName})` 仅非 undefined/null 依次加 query（status→toolName），`.d.mts` 增加 `toolName?: string`。
测试扩展 `ToolApprovalServiceTest` 首个流程（`(EXECUTED," create_refund ")` 命中、`create_note` 空、空白/129 `INVALID_REQUEST`）与 SDK approvals query（`?status=pending&toolName=create_refund`）；默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0167.log`），Node **23/23**、tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55501`，一次性容器已清理，`target/postgres-acceptance-v0167.log`）。无 schema/迁移/事件。

## 124. 真实浏览器审批 toolName 过滤验收（已验证，v0.168）

`embed-sdk/acceptance/browser-host.html` 在 approvals 检查后调用 `listApprovals(runId,{status:'pending',toolName:'create_refund'})` 断言空数组；再调用 `toolName:'   '`，捕获 error.status/code 断言 400/`invalid_request`；报告新增 `approvalToolNameFiltered=true`。只验证空审批与参数校验，有数据的 status/toolName 过滤由 JDBC 测试覆盖；仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.167.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_3c427460405746f4a3bc4421bb9db9d0`、`chatRun=run_3eedeb2f01e84449aa48ba4a9abc15cd`、`iframeRun=run_1a6d7163a42b4324aa1a9e6b7643e3e3`，`approvalToolNameFiltered=true`、`approvalStatusFiltered=true`、`eventsAfterFiltered=true`、`sessionsTitleFiltered=true`、`runsStatusFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0168.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.167 生产代码，端口 55501），Node 仍 **23**。

## 125. 会话列表 updatedAfter 过滤（已验证，v0.169）

`GET /v1/sessions` 新增可选 `updatedAfter`：Controller 用 `OffsetDateTime.parse(value).toInstant()` 解析带时区偏移 ISO-8601 instant，非法返回 400 `invalid_request`；只返回 `updatedAt` 严格晚于该时刻的会话。`SessionRepository` 新增九参 `listOwned(...,limit,titleContains,Instant updatedAfter)`，null 委托旧八参；`InMemorySessionRepository` 与 `JdbcSessionRepository` 在 title 之后、keyset/LIMIT 前过滤（JDBC `AND updated_at > ?`，`JdbcValues.timestamp`），仍按四字段 owner 精确 scope。`SessionService.list(principal,limit,cursor,title,Instant)` 新重载，旧重载委托 null。SDK `listSessions({limit,cursor,title,updatedAfter})` 仅非 undefined/null 时附加 query，`.d.mts` 加 `updatedAfter?: string`。可与 title/cursor 组合 AND，keyset 在过滤序列续页；无新字段/schema/迁移/事件。
测试扩展 `SessionServiceTest`（after+title 严格下界）、`JdbcSessionRepositoryListTest`（H2 SQL 同组合）、`PlatformApiTest`（`updatedAfter=not-a-time` 为 400）、SDK `listSessions` query encoding（`updatedAfter=2026-12-01T00%3A00%3A00Z`）。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0169.log`），Node **23/23**、tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55502`，一次性容器已清理，`target/postgres-acceptance-v0169.log`）。

## 126. 真实浏览器会话 updatedAfter 过滤验收（已验证，v0.170）

`embed-sdk/acceptance/browser-host.html` 在 title 校验后调用 `listSessions({limit:50,title:'SDK ACCEPTANCE',updatedAfter:new Date(Date.now()-300000).toISOString()})` 断言包含本次 session；调用未来 `Date.now()+3600000` 的 updatedAfter 断言空数组；调用 `updatedAfter:'not-a-time'` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `sessionsUpdatedAfterFiltered=true`。使用浏览器当前时间作 smoke 水印，仅验证近期会话与未来排空；严格毫秒边界与 JDBC/H2 SQL 由 v0.169 测试覆盖。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.169.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_1aab1292105447598bcff84bda30fbd9`、`chatRun=run_c038126ae2484436a3e611dd63bcec8b`、`iframeRun=run_03e9472fbe3146f6a09876a307ed7288`，`sessionsUpdatedAfterFiltered=true`、`sessionsTitleFiltered=true`、`approvalToolNameFiltered=true`、`eventsAfterFiltered=true`、`sessionsTitleInvalidRejected=true`、`runsStatusFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0170.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.169 生产代码，端口 55502），Node 仍 **23**。

## 127. 会话运行列表 createdAfter 过滤（已验证，v0.171）

`GET /v1/sessions/{sessionId}/runs` 新增可选 `createdAfter`：Controller 先认证后用 `OffsetDateTime.parse(value).toInstant()` 解析带时区偏移 ISO-8601 instant，非法返回 400 `invalid_request`；只返回 `createdAt` 严格晚于该时刻的 run。`RunStore` 新增六参 `listBySession(..., limit, RunStatus status, Instant createdAfter)`，null 委托旧五参；`InMemoryRunStore` 与 `JdbcRunStore` 在 status 之后、keyset/LIMIT 前过滤（JDBC `AND created_at > ?`，`JdbcValues.timestamp`）；仍先由 `RunService` 做 session 四字段 owner 校验。`RunService.listRuns(...,Instant)` 新重载，旧重载委托 null。SDK `listRuns(sessionId,{limit,cursor,status,createdAfter})` 仅非 undefined/null 时附加 query，`.d.mts` 加 `createdAfter?: string`。可与 status/cursor 组合 AND，keyset 在过滤序列续页；无新字段/schema/迁移/事件。
测试扩展 `RunServiceTest`（succeeded+createdAfter 与严格等值边界）、`JdbcRunStoreListBySessionTest`（H2 SQL 同组合）、`PlatformApiTest`（`createdAfter=not-a-time` 为 400）、SDK `listRuns` query encoding（`createdAfter=2026-12-01T00%3A00%3A00Z`）。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0171.log`），Node **23/23**、tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55503`，一次性容器已清理，`target/postgres-acceptance-v0171.log`）。

## 128. 真实浏览器运行 createdAfter 过滤验收（已验证，v0.172）

`embed-sdk/acceptance/browser-host.html` 在 runs status 检查后调用 `listRuns(sessionId,{limit:50,status:'succeeded',createdAfter:new Date(Date.now()-300000).toISOString()})` 断言包含本次 run；调用未来 `Date.now()+3600000` 的 createdAfter 断言空数组；调用 `createdAfter:'not-a-time'` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `runsCreatedAfterFiltered=true`。使用浏览器当前时间作 smoke 水印，仅验证近期 run 与未来排空；严格毫秒边界与 JDBC/H2 SQL 由 v0.171 测试覆盖。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.171.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_d71bdf4bba7947799703e5e33dcf4851`、`chatRun=run_ec38679562af4da2a507653f7f118d89`、`iframeRun=run_b19bbcaad9834bc6979c48a399d3568f`，`runsCreatedAfterFiltered=true`、`runsStatusFiltered=true`、`sessionsUpdatedAfterFiltered=true`、`approvalToolNameFiltered=true`、`eventsAfterFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0172.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.171 生产代码，端口 55503），Node 仍 **23**。

## 129. 运行事件 type 过滤（已验证，v0.173）

`GET /v1/runs/{runId}/events` 新增可选 `type`：trim 后必须 1–64 字符，否则 400 `invalid_request`。`RunService` 新增 `eventsAfter(principal,runId,afterSequence,String requestedType)`，旧三参重载委托 null；先 `requireOwned`，再校验 type，调用既有 `runs.eventsAfter` 后按公共 `RunEvent.type` 精确过滤，可与 after 组合 AND，未知类型返回空数组，不报错。`RunController.events` 接 `type`；after/type 均缺省保留 `runs.events`，仅 type 时用 after=0 后过滤；无新事件/字段/schema/迁移，不改变 sequence 升序与权限。
SDK `listEvents(runId,{after,type})` 仅非 undefined/null 时依次附加 after、type query，`.d.mts` 加 `type?: string`。测试扩 `RunServiceTest`（message.delta→[3,4]、未知空、空白/65 `INVALID_REQUEST`）、`PlatformApiTest`（after=2&type=message.delta 仅 delta、不含 run.completed、空白 type 400）、SDK listEvents（`?after=2&type=run.completed`）。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0173c.log`），Node **23/23**、tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55504`，一次性容器已清理，`target/postgres-acceptance-v0173.log`）。

## 130. 真实浏览器事件 type 过滤验收（已验证，v0.174）

`embed-sdk/acceptance/browser-host.html` 在 events after 检查后调用 `listEvents(runId,{type:'message.delta'})`，断言返回数量等于 SSE 统计的 message.delta 数量且每项 type 正确；调用 `listEvents(runId,{after:lastSequence-1,type:'run.completed'})` 断言仅一条终态；调用未知类型 `no.such-browser-event` 断言空数组；`type:'   '` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `eventsTypeFiltered=true`。只验证公共事件过滤，不新增事件/字段/权限；仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.173.0-SNAPSHOT.jar` 实跑 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_87af8ec93429411886ff633d4baa814d`、`chatRun=run_33134da0e01f4087989d7b9971493ba6`、`iframeRun=run_455fea57aef6402cb96b7d8d5138993d`，`eventsTypeFiltered=true`、`eventsAfterFiltered=true`、`runsCreatedAfterFiltered=true`、`sessionsUpdatedAfterFiltered=true`、`approvalToolNameFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0174.log`。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.173 生产代码，端口 55504），Node 仍 **23**。

## 131. SSE 事件流 type 过滤（已验证，v0.175）

`RunEventStreamService` 新增四参 `open(principal,runId,afterSequence,String requestedType)`，旧三参委托 null；在既有 after 非负检查并 `runs.requireOwned` 后校验 type（strip 后 1–64 字符，否则 400 `invalid_request`）。pump 用既有 `runs.eventsAfter` 读取全部事件，仅对匹配 type 的事件 `emitter.send`，但每个事件无论是否匹配都推进内部 cursor；run 终态仍 `complete()`（即使无匹配事件）。事件 id 仍原 sequence，after/Last-Event-ID 和公共 RunEvent 字段不变；未知类型合法但无 data 事件。`RunController.stream` 接可选 `type`；SDK `streamRun(runId,{after,signal,type})` 仅非 undefined/null 时把编码的 type 追加到 SSE URL query，`.d.mts` 加 `type?: string`。无 schema/迁移/新事件。
测试扩展 `PlatformApiTest.sseReplaysStoredEventsAndClosesAtTerminalState`（`after=0&type=message.delta` 返回非空且全为 delta、空白 type 400）与 SDK streamRun URL（`after=2&type=run.completed`）。首次 `mvn test` 在 `PersistenceRestartTest` 关闭扩展上下文时因无法删除 Windows 临时 SQLite `agentx-queue.db` 报错（`target/maven-test-v0175.log`，非断言失败）；重跑 **326 run / 322 pass / 4 skipped**（`target/maven-test-v0175b.log`）。Node **23/23**、tsc strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**（`-HostPort 55505`，一次性容器已清理，`target/postgres-acceptance-v0175.log`）。

## 132. SSE 错误响应 JSON 协商修复与浏览器 type 过滤验收（已验证，v0.176）

真实浏览器调用 `streamRun(runId,{after:0,type:'   '})`（`Accept: text/event-stream`）发现 `AgentXEmbedError status=500, code=''`：`ApiExceptionHandler` 返回的 `ErrorView` 被内容协商为 500，而默认 Maven 的 SSE 测试未带 `Accept`，仍为 400。修复：`ApiExceptionHandler.handle(PlatformException)` 与 `malformedBody` 的 `ResponseEntity` 显式 `contentType(MediaType.APPLICATION_JSON)`；状态码映射、安全文案和 `WWW-Authenticate` 不变。`PlatformApiTest` SSE 测试增加带 `Accept: text/event-stream` 的空白 type 原始请求，断言 400 且响应体含 `"code":"invalid_request"`。
`embed-sdk/acceptance/browser-host.html` 新增 `streamRun(runId,{after:0,type:'message.delta'})` 回放断言数量等于 SSE counts 且每项 type 正确；空白 type 的 `streamRun` 捕获 error 断言 400/`invalid_request`；报告新增 `streamEventsTypeFiltered=true`。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0176.log`）；真实浏览器 `BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_fb3bc2e16d534c9eaff9fc72fe62e2a7`、`chatRun=run_97fc3566f3434ffeb0702d813e32a9c3`、`iframeRun=run_edc90fb6e66f43eb98f27fd116453c9b`，`streamEventsTypeFiltered=true`、`eventsTypeFiltered=true`、`eventsAfterFiltered=true`，日志 `target/browser-acceptance-v0176c.log`（失败日志 `v0176`/`v0176b` 保留）。Node 与 tsc 仍沿用 v0.175（Node 23、tsc 0；SDK 未改）。Docker Desktop 引擎在启动尝试后仍不可用（无运行中 Docker 进程，`docker version` 连接失败），未重跑 v0.176 PG；最后成功 PG 是 v0.175 **326/326**（端口 55505，`target/postgres-acceptance-v0175.log`），本次仅改 HTTP 错误响应 Content-Type，由默认 Maven 与真实浏览器覆盖。

## 133. Web Component sendMessage 返回最终 RunView（已验证，v0.177）

`<agentx-chat>.sendMessage(text?)` 初始 `finalResult=null`；仅收到 `run.completed` 并调用既有 `client.waitForRun` 得到 `finalRun` 后，在派发 `agentx-run-complete` 前设置 `finalResult=finalRun`，函数最终返回；失败/取消/异常/空文本/正在发送早退均返回 null。原有 SSE 事件/DOM/状态/abort 行为不变；`agentx-chat.d.mts` 返回类型改 `Promise<RunView | null>`，embed README 同步。
`agentx-chat.test.mjs` 首个流程改为直接 `const pending=element.sendMessage('hello')` 与 `agentx-run-complete` Promise 并行等待，断言返回值 deepEqual 事件详情；其他测试仍覆盖表单 submit。`browser-host.html` 在聊天验收中 `const sentChatRun=await sent` 并断言 `runId/reply` 与 `chatRun` 一致，输出 `chatSendReturnedRun=true`。Node 仍 **23/23**（`target/node-v0177-*.log`）、tsc strict NodeNext exit 0；真实浏览器使用 0.175 JAR（含 v0.176 错误修复）`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_a850ba84ad3444609f263c44aae97d9d`、`chatRun=run_7514717023ae40fda70b59528b545789`、`iframeRun=run_1414ca6a380b4aabb95d694d9dc68413`，`chatSendReturnedRun=true`、`streamEventsTypeFiltered=true`、`eventsTypeFiltered=true`，日志 `target/browser-acceptance-v0177.log`。无 Java 改动：Maven 沿用 v0.176 **326/322/4 skipped**；PG 仍因 Docker Desktop 引擎不可用未重跑，最后成功为 v0.175 **326/326**（端口 55505）。

## 134. 浏览器 SSE 未知 type 与 401 错误协商验收（已验证，v0.178）

`embed-sdk/acceptance/browser-host.html` 在空白 type 检查后调用 SDK `streamRun(runId,{after:0,type:'no.such-browser-event'})` 遍历消费并断言 0 事件且迭代正常结束；再用 `new AgentXEmbedClient({baseUrl,token:'not-a-valid-browser-token'})` 请求已存在 run 的 SSE（`type:'run.completed'`），捕获 error 断言 `status===401`、`code==='unauthenticated'`；报告新增 `streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`。仅真实浏览器验收，无生产/API/DB 改动；临时服务/SQLite/loopback/浏览器 profile finally 清理。
使用 0.175 JAR（已包含 v0.176/ApiExceptionHandler 修复）运行脚本 exit 0，`sdkRun=run_e49ac41494a244c8922711f7b7f1a169`、`chatRun=run_0d0519d924124eeb9031571af389031e`、`iframeRun=run_85ed2d3a967a4926bae7de3727b9ca09`，`streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`、`streamEventsTypeFiltered=true`、`chatSendReturnedRun=true`、`eventsTypeFiltered=true`、`theme=#111827`，日志 `target/browser-acceptance-v0178.log`（此脚本输出不含历史 PASSED 标题行，但退出码 0 且全部结果 true）。无 Java 改动：Maven 沿用 v0.176 **326 run / 322 pass / 4 skipped**；Node/tsc 沿用 v0.177 **23/23**、tsc 0；PG 因 Docker Desktop 引擎仍不可用沿用最后成功 v0.175 **326/326**（端口 55505）。

## 135. Web Component cancel 返回服务端 RunView（已验证，v0.179）

`<agentx-chat>.cancel()`：无 `_client`/`_runId`/`_sending` 时返回 `null`；调用 `client.cancelRun` 后保存并返回服务端 `RunView`（仍设置 `_statusText('Cancelling…')`）；请求抛错时按既有行为 `_dispatchError(error)` 并返回 `null`。原 SSE 终态事件、取消按钮/Escape 快捷键与 DOM 行为不变；`agentx-chat.d.mts` 改 `cancel(): Promise<RunView | null>`，embed README 同步。无服务端/API/DB 改动。
`agentx-chat.test.mjs` 的 Escape 取消测试让 mock `cancelRun` 返回 `{runId:'run_chat',status:'cancelled'}`，验证 Escape 仍调用一次后，直接 `await element.cancel()` 断言返回 same object 且调用两次。Node 全量 **23/23**（`target/node-v0179-*.log`），tsc strict NodeNext exit 0；无 Java 改动：Maven 沿用 v0.176 **326/322/4 skipped**，PG 沿用最后成功 v0.175 **326/326**（Docker Desktop 引擎仍不可用，未重跑 PG）。

## 136. Web Component sessionId/runId 只读 getter（已验证，v0.180）

`AgentXChatElement` 增加公开只读 getter：`sessionId` 优先 `_sessionId`，其次 trim 后的 `session-id` 属性，均空为 null；`runId` 返回 `_runId` 或 null；`newSession()` 后两者 null。不暴露 token/client、无 setter/服务端 API，既有 sendMessage/cancel/事件/DOM 行为不变；`agentx-chat.d.mts` 加 `readonly sessionId/runId: string | null`。测试 `agentx-chat.test.mjs` resume 流程断言 `sessionId==='sess_resume'`、`runId===run.runId` 及 newSession 归空；`browser-host.html` 在聊天完成后断言 getter 与 chatRun 一致并输出 `chatIdentityGetters=true`。
Node 仍 **23/23**（`target/node-v0180-*.log`）、tsc strict NodeNext exit 0。真实浏览器（0.175 JAR 含 v0.176 修复）exit 0：`chatRun=run_18421521010a4aaba55d38ddd2342583`、`iframeRun=run_38533e3536444afd8830b3a1f4c95f7d`，`chatIdentityGetters=true`、`chatSendReturnedRun=true`、`streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`、`theme=#111827`，日志 `target/browser-acceptance-v0180.log`（首行未含 sdkRun 值；退出 0 与结果字段为准）。无 Java 改动：Maven 沿用 v0.176 **326/322/4 skipped**；PG 因 Docker Desktop 引擎不可用沿用最后成功 v0.175 **326/326**（端口 55505）。

## 137. Node 第二宿主 SDK 验收再跑（已验证，v0.181）

在 SDK/组件 v0.177–v0.180 增量后运行 `./scripts/verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.175.0-SNAPSHOT.jar`（0.175 JAR 含 v0.176 的 ApiExceptionHandler 修复，服务端自那以后未改）：临时 Echo+SQLite+loopback，Node 宿主仅使用 `AgentXEmbedClient` 完成 createSession→startRun→streamRun(SSE)→waitForRun→listEvents；finally 清理。输出 `session=sess_7559b5ed36014dad891660c41aba4332`、`run=run_45cf977d70e9432cb4bcc602a50d74d2`、`terminal=run.completed`、events 含 queued/started/4 deltas/completed、`lastSequence=7`、`reply=AgentX Echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`，日志 `target/embed-sdk-acceptance-v0181.log`。无生产/测试改动；Maven 沿用 v0.176 **326/322/4 skipped**，Node/tsc 沿用 v0.180 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功为 v0.175 **326/326**（端口 55505）。

## 138. 当前树 Maven/Node 基线重验（已验证，v0.182）

在 v0.181 后对当前工作树重新运行 `mvn -s target\local-build-settings.xml test` 与四个 Node 测试文件：Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0182.log`），Node **23/23**（SDK10+chat7+iframe-config4+iframe-host2，`target/node-v0182-*.log`）。无生产/测试改动、无 schema/迁移。PostgreSQL 实库因 Docker Desktop 引擎仍不可用（`docker version` npipe 连接失败）未重跑；最后成功实库仍是 v0.175 **326/326**（端口 55505）。v0.176 后生产变化仅为 SSE 错误 JSON 响应 `Content-Type`，由默认 Maven 与真实浏览器覆盖。

## 139. 运行事件列表 limit 上限（已验证，v0.183）

`GET /v1/runs/{runId}/events` 新增可选 `limit`（整数 1–500，否则 400 `invalid_request`）；`RunService.eventsAfter` 新增五参 `(principal,runId,afterSequence,requestedType,Integer requestedLimit)`，旧重载委托 null；先 `requireOwned`、原 type 校验，再 limit 校验；`runs.eventsAfter` 读取后按 type 精确过滤，再按 sequence 升序截取前 N 条，不新增响应头/字段/事件/schema/迁移。调用方可用最后一条 sequence 作下一次 after；等于 N 时可能仍有后续。`RunController.events` 接 limit；after/type/limit 全缺省仍走原 events。SDK `listEvents(runId,{after,type,limit})` 依次非 null 附加 query，`.d.mts` 加 `limit?: number`。
测试扩展 `RunServiceTest`（type+limit 返回首条、0/501 INVALID_REQUEST）、`PlatformApiTest`（`after=2&type=message.delta&limit=1` 仅 sequence3 不为4、limit=0 为 400）与 SDK listEvents query（`?after=2&type=run.completed&limit=1`）。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0183.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0183-*.log`）。PostgreSQL 未重跑：Docker Desktop 引擎仍不可用（`verify-postgres.ps1` 报 Docker engine not running，`target/postgres-acceptance-v0183.log`）；最后成功 PG 仍为 v0.175 **326/326**（端口 55505）。

## 140. 真实浏览器事件 limit 续页验收（已验证，v0.184）

`embed-sdk/acceptance/browser-host.html` 在 events type 检查后调用 `listEvents(runId,{type:'message.delta',limit:1})` 断言恰好一条 delta；再用该 sequence 作为 after、同 type 调 `listEvents` 断言返回 `counts['message.delta']-1` 条、全为 delta 且 sequence 严格大于首条；`listEvents(runId,{limit:0})` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `eventsLimitFiltered=true`。仅公共 events 查询，无新事件/字段/权限；临时服务/SQLite/loopback/profile finally 清理。
`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.183.0-SNAPSHOT.jar` exit 0：`iframeRun=run_e198c8647abf4da7b08f02d7c2869f61`（日志未保留 sdkRun/chatRun 行），`eventsLimitFiltered=true`、`eventsTypeFiltered=true`、`eventsAfterFiltered=true`、`streamEventsTypeFiltered=true`、`chatIdentityGetters=true`、`lastSequence=7`、`theme=#111827`，日志 `target/browser-acceptance-v0184.log`。无 Java 改动：Maven 沿用 v0.183 **326/322/4 skipped**；Node/tsc 沿用 v0.183 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功 v0.175 **326/326**（端口 55505）。

## 141. Web Component null 返回契约测试（已验证，v0.185）

`agentx-chat.test.mjs` 的 429 错误流程从表单 submit 改为 `const pending=element.sendMessage('hello')`，与 `agentx-error` Promise 并行等待并断言 `result===null`、error 详情不变；其他测试仍覆盖表单 submit。Escape 取消测试在成功返回 RunView 且再次调用后设 `_sending=false`，断言 `await element.cancel()===null`。仅测试/文档，无生产/API/DB 改动。Node **23/23**（`target/node-v0185-*.log`）、tsc strict NodeNext exit 0；无 Java 改动：Maven 沿用 v0.183 **326/322/4 skipped**；Docker Desktop 引擎仍不可用，PG 沿用最后成功 v0.175 **326/326**（端口 55505）。

## 142. run 审批列表 limit 上限（已验证，v0.186）

`GET /v1/runs/{runId}/approvals` 新增可选 `limit`（整数 1–200，否则 400 `invalid_request`）。`ToolApprovalService.list(runId,status,toolName)` 保留委托新四参 `(runId,status,toolName,Integer requestedLimit)`；授权版新增五参 `(actor,runId,status,toolName,limit)`，旧四参委托 null。保持 `requireViewableRun`、非 RUNNING run 的 PENDING→CANCELLED 归一化、status/toolName 校验与 AND 过滤；limit 在副作用前校验，归一化后过滤并按存储原创建顺序返回前 N 条（`subList`），不新增响应头/字段/游标/权限/事件。`ApprovalController.list` 接 limit；SDK `listApprovals(runId,{status,toolName,limit})` 仅非 null 时按 status→toolName→limit 附加 query，`.d.mts` 加 `limit?: number`。无 schema/迁移/新事件。
`ToolApprovalApiTest` 在两审批后断言 `?limit=1` 仅返回 apr_api_1（不含 apr_api_2）、limit 0/201 为 400；SDK 测试 query 为 `?status=pending&toolName=create_refund&limit=1`。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0186.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0186-*.log`）。Docker Desktop 引擎仍不可用（本轮 `docker version` npipe 失败），PG 未重跑；最后成功 v0.175 **326/326**（端口 55505）。

## 143. 真实浏览器审批列表 limit 验收（已验证，v0.187）

`embed-sdk/acceptance/browser-host.html` 在审批 toolName 非法值检查后调用 `client.listApprovals(runId,{limit:1})`，断言仍为空数组（Echo run 无审批）；调用 `{limit:0}` 捕获 error 断言 `status===400`、`code==='invalid_request'`；报告新增 `approvalLimitFiltered=true`。仅公共查询，无新服务端行为/字段/事件；临时服务/SQLite/loopback/profile finally 清理。截断由 v0.186 的 `ToolApprovalApiTest` 覆盖（两个审批、limit=1 仅首个）。
0.186 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`approvalLimitFiltered=true`、`approvalStatusFiltered=true`、`approvalToolNameFiltered=true`、`eventsLimitFiltered=true`、`streamEventsTypeFiltered=true`、`chatIdentityGetters=true`、`lastSequence=7`、`theme=#111827`，日志 `target/browser-acceptance-v0187.log`（脚本未保留 run ID 行）。无 Java 改动：Maven 沿用 v0.186 **326/322/4 skipped**；Node/tsc 沿用 v0.186 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功 v0.175 **326/326**（端口 55505）。

## 144. Web Component sendMessage 可选幂等键（已验证，v0.188）

`AgentXChatElement.sendMessage(text, options = {})` 对 `options ?? {}` 解构 `idempotencyKey`，调用 `client.startRun(sessionId,message,{idempotencyKey})`；`undefined` 时沿用 SDK `defaultIdempotencyKey()`，非空值由服务端按既有 `Idempotency-Key` 规则校验（客户端不校验/不截断）。错误/取消/重复发送返回 null、事件/DOM 行为不变；幂等范围是同一 session（组件新建 session 后重试需宿主固定 session）。`agentx-chat.d.mts` 更新 `sendMessage(text?,options?:{idempotencyKey?:string}) : Promise<RunView|null>`，embed README 同步。
`agentx-chat.test.mjs` 首次 sendMessage 传 `{idempotencyKey:'chat-idem-1'}`，断言 `/v1/sessions/sess_chat/runs` 请求头 `Idempotency-Key==='chat-idem-1'`，仍验证返回值/事件/DOM；其余用默认行为。Node 仍 **23/23**（`target/node-v0188-*.log`）、tsc strict NodeNext exit 0。无 Java 改动：Maven 沿用 v0.186 **326/322/4 skipped**；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功 v0.175 **326/326**（端口 55505）。v0.187 的真实浏览器 smoke 已覆盖默认 sendMessage 路径；本轮可选 header 透传由 Node 单测覆盖。

## 145. 真实浏览器聊天幂等键重放验收（已验证，v0.189）

`embed-sdk/acceptance/browser-host.html` 用固定测试键 `browser-chat-idempotency-v0189` 调 `chat.sendMessage(message,{idempotencyKey:chatIdempotencyKey})`；聊天完成且 reply 匹配后，用 `client.startRun(chatRun.sessionId,message,{idempotencyKey:chatIdempotencyKey})` 重放并断言返回同一 `runId`；报告新增 `chatIdempotencyReplayed=true`。测试键是公开合成值，只作幂等键、同 session 范围；临时服务/SQLite/loopback/profile finally 清理。无新服务端语义/字段/事件。
0.188 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`chatIdempotencyReplayed=true`、`chatSendReturnedRun=true`、`chatIdentityGetters=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`lastSequence=7`、`theme=#111827`，日志 `target/browser-acceptance-v0189.log`（脚本未保留 run ID 行）。无 Java 改动：Maven 沿用 v0.186 **326/322/4 skipped**；Node/tsc 沿用 v0.188 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功 v0.175 **326/326**（端口 55505）。

## 146. 审批投票历史 limit 上限（已验证，v0.190）

`GET /v1/runs/{runId}/approvals/{approvalId}/votes` 新增可选 `limit`（整数 1–200，否则 400 `invalid_request`）。`ToolApprovalService.votes(actor,runId,approvalId)` 保留委托四参 `(..., Integer requestedLimit)`；先保持 `requireViewableRun` 与原 run/approval 归属校验（404 不变），再验证 limit；读取 `approvals.votes(approvalId)` 后按既有 `(decidedAt,approverExternalUserId)` 升序返回前 N 条，不改票信息/理由/事件/审批权限，不新增游标/响应头/字段。`ApprovalController.votes` 接 limit；SDK `listApprovalVotes(runId,approvalId,{limit})` 仅非 undefined/null 时附加 query，`.d.mts` 同步 options。无 schema/迁移/新事件。
`ToolApprovalServiceTest` quorum 两条票后断言 `votes(...,1)` 仅首票 alice、limit 0/201 为 INVALID_REQUEST；SDK 测试 query 为 `?limit=1`。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0190.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0190-*.log`）。Docker Desktop 引擎仍不可用（本轮 `docker version` npipe 失败），PG 未重跑；最后成功 v0.175 **326/326**（端口 55505）。

## 147. PostgreSQL 16 实库验收恢复（已验证，v0.191）

此前 v0.176–v0.190 期间 Docker Desktop 引擎不可用；排查发现 WSL `LxssManager` 服务为 Stopped。执行 `Start-Service -Name LxssManager` 成功后 `wsl -l -q` 可见 `docker-desktop`，再启动 `C:\Program Files\Docker\Docker\Docker Desktop.exe`，轮询至 `docker version` 返回 Server **29.6.1**。在当前 v0.190 树（版本 bump 前）运行 `./scripts/verify-postgres.ps1 -HostPort 55508 -MavenRepoLocal target\build-m2`（`MAVEN_ARGS=-s target\local-build-settings.xml`）：脚本启动一次性 `postgres:16-alpine` 容器 `agentx-pg-verify`，设置 `AGENTX_PG_TEST_*` 跑全量 Maven，finally 恢复环境并 `docker rm -f` 清理。最终全量 **326 run / 326 pass / 0 failures / 0 errors / 0 skipped**（89+53+38+15+14+117），输出 `PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55508/agentx_test` 与 `Removing disposable container 'agentx-pg-verify'...`，日志 `target/postgres-acceptance-v0191.log`。无生产/测试代码改动、无 schema/迁移；默认无 PG Maven 仍 v0.190 **326/322/4 skipped**（`target/maven-test-v0190.log`），Node/tsc 仍 **23/23**、tsc 0。Docker 引擎现已恢复可用。

## 148. PostgreSQL 备份/恢复演练重验（已验证，v0.192）

在 Docker/WSL 已恢复且 v0.191 当前树通过 PostgreSQL 实库验收后，运行 `./scripts/verify-postgres-backup-restore.ps1 -HostPort 55509 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`：一次性 `postgres:16-alpine` 容器 `agentx-pg-backup`，先 `verify-postgres.ps1 -KeepContainer` 跑全量实库 Maven，再 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore`，比较 schema version 与 13 张 AgentX 表逐表行数；finally 恢复 `MAVEN_ARGS` 并 `docker rm -f` 清理。无生产/测试代码或迁移改动，是恢复演练而非 down migration/PITR/生产定时备份。
结果：全量 **326 run / 326 pass / 0 failures / 0 errors / 0 skipped**；`pg_dump completed`、`pg_restore completed`；`schema version after restore=12`；13 表一致：schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、tool_approval=0、quota_window=0、cost_window=0、oauth_authorization_state=0、oauth_user_connection=0、audit_siem_cursor=0、tool_approval_vote=0、schema_migration_history=12；输出 `POSTGRES BACKUP/RESTORE DRILL PASSED`；`docker ps -a --filter name=agentx-pg-backup` 无残留；日志 `target/postgres-backup-restore-v0192.log`。默认 Maven 仍 v0.190 **326/322/4 skipped**，Node/tsc **23/23**、tsc 0。

## 149. Node 第二宿主 SDK limit 查询验收（已验证，v0.193）

`embed-sdk/acceptance/node-host.mjs` 在既有 SSE→waitForRun→listEvents 完成态核查后，调用 `client.listEvents(started.runId,{limit:1})` 断言为 1 条，再调用 `client.listApprovals(started.runId,{limit:1})` 断言 Echo run 仍为空数组；成功日志新增 `listLimits=true`。不修改服务端/SDK 实现、不改变临时服务/SQLite/loopback/finally 清理，不打印 token/secret。
以当前 v0.192 JAR 运行 `./scripts/verify-embed-sdk-acceptance.ps1`：`session=sess_95156fba58f2426b95388d6d3061597a`、`run=run_ef4f11ee25fb4a928736c6ba8fbd20fe`、`terminal=run.completed`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`，日志 `target/embed-sdk-acceptance-v0193.log`。无 Java/生产改动：Maven 沿用 v0.190 **326/322/4 skipped**；Node/tsc 沿用 v0.190 **23/23**、tsc 0；PostgreSQL 16 最近实库验收 v0.191 **326/326**（端口 55508）与 v0.192 备份恢复演练均通过。

## 150. 审批投票 limit 变更后的浏览器回归验收（已验证，v0.194）

v0.190 修改 `ToolApprovalService.votes` 与 `ApprovalController.votes` 后，v0.191/192/193 依次完成实库恢复、备份恢复演练与 Node 宿主验收；v0.194 用当前 v0.192 JAR 再跑真实无头浏览器 smoke，确认既有 SDK/Web Component/iframe 路径无回归。`./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.192.0-SNAPSHOT.jar` exit 0：`chatIdempotencyReplayed=true`、`chatSendReturnedRun=true`、`chatIdentityGetters=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`streamEventsTypeUnknownClosed=true`、`approvalStatusFiltered=true`、`approvalToolNameFiltered=true`、`sessionsTitleFiltered=true`、`runsCreatedAfterFiltered=true`、`a11ySemantics=true`、`axTreeSemantics=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0194.log`（脚本未保留 run ID 行）。无代码改动；Maven 仍 v0.190 **326/322/4 skipped**，Node/tsc **23/23**、tsc 0，PostgreSQL v0.191 **326/326** 与 v0.192 恢复演练保持。

## 151. run 列表 createdBefore 上界（已验证，v0.195）

`GET /v1/sessions/{sessionId}/runs` 新增可选 `createdBefore`（带偏移 ISO-8601 instant，非法 400 指出字段）。`RunStore.listBySession` 新增七参重载 `(sessionId,beforeCreatedAt,beforeRunId,limit,status,createdAfter,createdBefore)`；旧六参/五参委托 null。`InMemoryRunStore` 用 `createdAt.isBefore(createdBefore)`、`JdbcRunStore` 用参数化 SQL `created_at < ?`；与 status/createdAfter/keyset/limit 继续 AND，ownership 等前置校验不变；`RunService.listRuns` 七参重载旧六参委托 null；`RunController.parseInstant(value,field)` 支持 createdAfter/createdBefore。SDK `listRuns(sessionId,{...createdAfter,createdBefore})` 仅在非 undefined/null 时按序附加 query，`.d.mts` 同步 `createdBefore?: string`。无 schema/迁移/游标/事件变化。
测试扩展 `RunServiceTest`（succeeded + createdBefore=base+2s 仅 run_b）、`PlatformApiTest`（invalid createdBefore 400）与 SDK listRuns query（limit/status/createdAfter/createdBefore 编码一致）。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0195.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0195-*.log`）。真实 PostgreSQL 16 实库（Docker/WSL 已恢复）`verify-postgres.ps1 -HostPort 55510`：全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，一次性容器清理，日志 `target/postgres-acceptance-v0195.log`。

## 152. session 列表 updatedBefore 上界（已验证，v0.196）

`GET /v1/sessions` 新增可选 `updatedBefore`（带偏移 ISO-8601 instant，非法 400 并指出字段）。`SessionRepository.listOwned` 新增十参重载（updatedAfter 后加 `Instant updatedBefore`），旧九参/兼容重载委托 null；`InMemorySessionRepository` 按 `updatedAt.isBefore(updatedBefore)`、`JdbcSessionRepository` 用参数化 SQL `updated_at < ?`；与 token 五字段 scope、title、updatedAfter、keyset、limit 继续 AND，校验不变；`SessionService.list` 新增六参重载旧五参委托；`SessionController.parseInstant(value,field)` 覆盖 updatedAfter/updatedBefore；SDK `listSessions({...,updatedAfter,updatedBefore})` 仅非 undefined/null 时按序追加 query，`.d.mts` 同步 `updatedBefore?: string`。无 schema/迁移/新事件。
测试扩展 `SessionServiceTest`（updatedBefore=base+1s 严格排除等时 sess_b 只留 sess_a；title=REPORT + updatedBefore=base+2s 得 sess_b/sess_a）、`PlatformApiTest`（invalid updatedBefore 400）与 SDK listSessions query（limit/title/updatedAfter/updatedBefore 编码一致）。默认 Maven **326 run / 322 pass / 4 skipped**（`target/maven-test-v0196.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0196-*.log`）。真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55511`：全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，容器清理，日志 `target/postgres-acceptance-v0196.log`。

## 153. 真实浏览器时间上界过滤验收（已验证，v0.197）

`embed-sdk/acceptance/browser-host.html` 在 session updatedAfter 检查后新增 `listSessions({updatedAfter:now-5m,updatedBefore:now+1h,limit:50})` 必须包含刚创建的 session；`listSessions({updatedBefore:now-5m,limit:50})` 不得包含该 session；非法 `updatedBefore='not-a-time'` 捕获 400 `invalid_request`。在 run createdAfter 检查后新增 `listRuns(sessionId,{status:'succeeded',createdAfter:now-5m,createdBefore:now+1h,limit:50})` 必须含 `started.runId`；`listRuns(sessionId,{createdBefore:now-5m,limit:50})` 不含；非法 `createdBefore='not-a-time'` 400 `invalid_request`。报告新增 `sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`。仅验收无生产/API/DB 改动；临时服务/SQLite/loopback/profile finally 清理。
0.196 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`、`sessionsUpdatedAfterFiltered=true`、`runsCreatedAfterFiltered=true`、`sessionsTitleFiltered=true`、`runsStatusFiltered=true`、`chatIdempotencyReplayed=true`、`chatIdentityGetters=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0197.log`（脚本未保留 run ID 行）。无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.196 **326/326**（端口 55511）保持。

## 154. Web Component isSending 只读 getter（已验证，v0.198）

`AgentXChatElement` 增加 `get isSending(){return this._sending;}`，发送/取消处理期间为 true、结束恢复 false；不提供 setter、不暴露 token/client，不改变 sendMessage/cancel/事件/DOM/aria-busy 行为；`agentx-chat.d.mts` 添加 `readonly isSending: boolean;`，embed README 同步。`agentx-chat.test.mjs` 首次 `const pending=element.sendMessage(...)` 后立即断言 `element.isSending===true`，`Promise.all([completed,pending])` 后断言 false。Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0198-*.log`）；无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**，PostgreSQL v0.196 **326/326**（端口 55511）保持；v0.197 浏览器验收保持通过。

## 155. 真实浏览器 chat isSending 状态验收（已验证，v0.199）

`embed-sdk/acceptance/browser-host.html` 在 `chat.sendMessage(message,{idempotencyKey})` 后、等待完成前断言 `chat.isSending===true`（紧邻既有 `aria-busy==='true'` 检查）；在 `await chatCompleted` 与 `await sent` 后断言 `chat.isSending===false`；报告新增 `chatIsSendingState=true`。不改服务端/组件实现；临时服务/SQLite/loopback/profile finally 清理。0.196 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`chatIsSendingState=true`、`chatIdempotencyReplayed=true`、`chatSendReturnedRun=true`、`chatIdentityGetters=true`、`sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0199.log`（脚本未保留 run ID 行）。无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.196 **326/326**（端口 55511）保持。

## 156. chat isSending 错误后复位测试（已验证，v0.200）

`agentx-chat.test.mjs` 正常流程完成后断言 `element.isSending===false`；429 错误流程在 `Promise.all([errorEvent,pending])` 后断言 `result===null` 且 `element.isSending===false`。仅测试/文档，无生产/API/DB 改动。Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0200-*.log`）；无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**；PostgreSQL 16 v0.196 **326/326**（端口 55511）保持；v0.199 真实浏览器 `chatIsSendingState=true` 保持。

## 157. 嵌入体验边界与近期增量同步（文档，v0.201）

只更新 `README.md` 的“当前边界”嵌入体验条目及当前状态/里程碑 bullet：同步 v0.177/0.179 的 `sendMessage`/`cancel` resolve `RunView`、v0.180/0.198 的只读 `sessionId`/`runId`/`isSending`、v0.188 的可选 `idempotencyKey`；SDK 侧 v0.183/0.186/0.190 的 events/run approvals/votes `limit`、v0.195/0.196 的 run `createdBefore`/session `updatedBefore` 上界。浏览器 smoke 已覆盖这些路径但不改变 scope/授权；继续声明没有完整 UI 皮肤、审批面板、跨浏览器矩阵、严格 iframe sandbox/CSP 或完整可访问性验收。无代码/API/DB 变化；沿用 Maven **326/322/4 skipped**、Node/tsc **23/23**/0、PostgreSQL v0.196 **326/326**（端口 55511）以及 v0.199 浏览器 `chatIsSendingState=true`。

## 158. 跨 session 当前主体 run 列表（已验证，v0.202）

`GET /v1/runs` 需要当前 embed bearer token；返回仅当前 token `tenant/workspace/agent/externalUserId` 四字段拥有的跨 session `RunView[]`，按 `(createdAt DESC, runId DESC)` keyset；可选 `limit`（默认 50，1–200）、`cursor`（`X-AgentX-Run-Next-Cursor`）、`status`（大小写不敏感，其它 400）、`createdAfter`/`createdBefore`（带偏移 ISO-8601，否则 400 并指出字段；严格 `>`/`<`，可相等为空窗口）；过滤在 keyset/LIMIT 前以 AND 收窄。`RunStore.listOwned(...四 owner 字段,beforeCreatedAt,beforeRunId,limit,status,createdAfter,createdBefore)` 默认抛不支持；`InMemoryRunStore` 精确过滤四字段，`JdbcRunStore` 参数化 `WHERE tenant_id=? AND workspace_id=? AND external_user_id=? AND agent_id=?`；`RunService.listOwnedRuns` 4/5/6 参从认证 Principal 取 scope 并复用 RunCursor/limit/status 校验；`RunController` 新增 `@GetMapping("/runs")` 字面路由（与 `/v1/runs/{runId}` 不冲突）；SDK `listOwnedRuns({limit,cursor,status,createdAfter,createdBefore})` 调公开 `/v1/runs`，非 null 参数按 listRuns 顺序附 query，解包同名 nextCursor；`.d.mts` 同步。不是 admin 全局视图，不返回 input/prompt/参数/结果；单 session ownership 校验不变；无 schema/迁移/新事件。
测试扩展 `RunServiceTest`（同主体跨 session 三页 keyset、status+时间窗口、Bob run 排除、非法 limit/cursor）、`JdbcRunStoreListBySessionTest`（H2 跨 session keyset/状态窗口/Bob 隔离）、`PlatformApiTest`（成功含 runId、invalid createdBefore 400）与 SDK listRuns test（`/v1/runs`、query 顺序、Authorization、nextCursor null）。默认 Maven **326/322/4 skipped**（`target/maven-test-v0202.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0202-*.log`），真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55512` 全量 **326/326**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0202.log`。

## 159. 真实浏览器 owned run 列表验收（已验证，v0.203）

`embed-sdk/acceptance/browser-host.html` 在 run createdBefore 检查后调用 `client.listOwnedRuns({limit:50,status:'succeeded',createdAfter:now-5m,createdBefore:now+1h})`，断言 `items` 包含 `started.runId`；再调 `listOwnedRuns({limit:50,createdBefore:'not-a-time'})` 捕获并断言 400 `invalid_request`；报告新增 `ownedRunsListed=true`。只验证 SDK 公开路径与真实服务；无生产/API/DB 改动；临时服务/SQLite/loopback/CORS/profile finally 清理。0.202 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`ownedRunsListed=true`、`runsCreatedBeforeFiltered=true`、`sessionsUpdatedBeforeFiltered=true`、`chatIsSendingState=true`、`chatIdempotencyReplayed=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0203.log`（脚本未保留 run ID 行）。无 Java 改动：Maven 沿用 v0.202 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.202 **326/326**（端口 55512）保持。

## 160. run events 截断后续 sequence（已验证，v0.204）

新增 core record `RunEventPage(List<RunEvent> items, Long nextAfter)`；`RunService.eventsAfterPage` 复用 `requireOwned`/after/type/limit 校验，过滤后若 `filtered.size()>limit`，返回前 limit 条并把 `nextAfter` 设为本次最后一条 sequence，否则 null；旧 `eventsAfter` 委托其 `items()`，行为不变。`RunController.events` 改为 `ResponseEntity<List<RunEvent>>`：无过滤参数仍 `runs.events` 无头；其余用 `eventsAfterPage`，仅 `nextAfter!=null` 设置 `X-AgentX-Run-Event-Next-After`；响应体仍为 `RunEvent[]`。`NEXT_EVENT_AFTER_HEADER` 加入 CORS exposedHeaders（不使用 `*`/credentials，不是授权凭证）。SDK 新增 `listEventsPage(runId,{after?,type?,limit?})` → `{items,nextAfter}`（无头 null）；既有 `listEvents` 不变；`.d.mts`/README 同步。无 schema/迁移/新事件字段。测试扩展 `PlatformApiTest`（截断层 header=3、limit=50 后续无该头）与 SDK mock（limit=1 返回 `nextAfter:3`、无头 null；保留 listEvents query/Authorization/SSE 断言）。默认 Maven **326/322/4 skipped**（`target/maven-test-v0204.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0204-*.log`），真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55513` 全量 **326/326**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0204.log`。

## 161. 真实浏览器 events 分页响应头验收（已验证，v0.205）

`embed-sdk/acceptance/browser-host.html` 在既有 listEvents limit 检查后调用 `client.listEventsPage(started.runId,{type:'message.delta',limit:1})`，断言 `items.length===1`、类型 delta、`nextAfter===items[0].sequence`；再调用 `listEventsPage({type:'message.delta',after:deltaPage.nextAfter})` 断言返回 `counts['message.delta']-1` 条、sequence 均大于上一游标、`nextAfter===null`；报告新增 `eventsPageCursor=true`。复用真实 Echo 临时服务/SQLite/loopback/CORS/profile finally 清理；仅验收无生产/API/DB 改动。
0.204 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整 node 输出保存于 `target/browser-acceptance-v0205-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_d61be5817f8140bb8ba7880c97f2536e`、`chatRun=run_e86e62942eee441d824e496e8f55dc13`、`iframeRun=run_11de388b9dc944b388065e7b5d585a5d`、`sdkEvents={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`eventsPageCursor=true`、`eventsLimitFiltered=true`、`ownedRunsListed=true`、`chatIsSendingState=true`、`chatIdempotencyReplayed=true`、`theme=#111827`、`browser=headless-windows`。`target/browser-acceptance-v0205.log` 为脚本仅保留的末 30 行片段，完整证据以 `-full.log` 为准。无 Java 改动：Maven 沿用 v0.204 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.204 **326/326**（端口 55513）保持。

## 162. run approvals 列表 cursor 分页（已验证，v0.206）

新增 core record `ToolApprovalPage(List<ToolApproval> items, String nextCursor)`。`ToolApprovalService.listPage(runId,status,toolName,limit,cursor)` 复用 status/toolName/limit 校验、非 RUNNING run 的 PENDING→CANCELLED 归一化与 `approvals.findByRun` 的 `(created_at, approval_id)` 升序；`cursor` 用 `PendingApprovalCursor.decode` 校验长度/格式，非法返回 400 `invalid_request`，过滤后只保留严格位于 `(createdAt,approvalId)` 之后的记录；`filtered.size()>limit` 时返回前 limit 条并把 `nextCursor` 设为最后一条的 keyset 位置，否则 null（未带 limit 不产生 next）。旧 `list(...limit)` 委托 `listPage(...null).items()`，旧 `list(Principal,...)` 委托 `listPage(Principal,...null).items()`；`listPage(Principal,...)` 先 `requireViewableRun`（owner 或同 tenant/workspace/agent 的 approver；否则 404）。`ApprovalController` 的 run approvals GET 改为 `ResponseEntity<List<ToolApprovalView>>`，新增可选 `cursor`，截断时用既有 `NEXT_CURSOR_HEADER`=`X-AgentX-Approval-Next-Cursor`（CORS 已暴露；不是授权凭证，无截断/未带 limit 不返回）。SDK `listApprovalsPage(runId,{status,toolName,limit,cursor})` 用 `requestWithMeta` 返回 `{items,nextCursor}`；`listApprovals` 仍返回数组但可选透传 cursor；`.d.mts`/README 同步。无 schema/迁移/新事件。
测试扩展 `ToolApprovalApiTest`（limit=1 返回 header、cursor 下一页只第二审批且无 header、invalid cursor 400）与 SDK mock（`listApprovalsPage` query 顺序与 header → `{items,nextCursor:'cur_run'}`；旧 helper 保留）。默认 Maven **326/322/4 skipped**（`target/maven-test-v0206.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0206-*.log`），真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55514` 全量 **326/326**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0206.log`。

## 163. 审批投票历史 cursor 分页（已验证，v0.207）

新增 core `ApprovalVoteCursor(Instant decidedAt, String approverExternalUserId)`（v1 URL-safe base64，approver id 内层 base64 避免冒号歧义）与 `ApprovalVotePage(items,nextCursor)`。`ToolApprovalService.votesPage(Principal,runId,approvalId,limit,cursor)` 先 `requireViewableRun`，按 approvalId 查找且 runId 必须匹配否则 404；limit 仍 1–200 否则 400；cursor 复用 `MAX_CURSOR_LENGTH`/非法 400 `invalid_request`；在 `approvals.votes` 既有 `(decidedAt,approverExternalUserId)` 升序上只保留严格位于 cursor 之后的票；`limit` 截断时 nextCursor 为最后一条位置，否则 null（未带 limit 无 next）。旧 `votes(...limit)` 委托 votesPage(...null).items()。`ApprovalController.votes` 返回 `ResponseEntity<List<ApprovalVoteView>>`，新增 `cursor`，截断设置新常量 `X-AgentX-Approval-Vote-Next-Cursor`，无截断/未带 limit 不设置；该头加入 CORS exposedHeaders（不使用 `*`），不是授权凭证且每次重新执行归属/可见性检查。SDK `listApprovalVotesPage(runId,approvalId,{limit,cursor})` 用 `requestWithMeta` 返回 `{items,nextCursor}`；`listApprovalVotes` 仍返回数组但可选透传 cursor；`.d.mts`/README 同步。无 schema/迁移/新事件。
测试扩展 JDBC `ToolApprovalServiceTest`（两票 votesPage limit=1：第一页 alice+nextCursor、第二页 bob 且 nextCursor null、invalid cursor 400）与 SDK mock（votes page query `?limit=1&cursor=vote_cur`、header→nextCursor `vote_next`，旧 listApprovalVotes(limit=1) 仍返回数组）。默认 Maven **326/322/4 skipped**（`target/maven-test-v0207.log`），Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0207-*.log`），真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55515` 全量 **326/326**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0207.log`。

## 164. 审批投票 cursor HTTP 路由验收（已验证，v0.208）

`ToolApprovalApiTest` 在同一 run（取消前）追加第三审批 `apr_votes_page`（`call_vote`，合成 `orderId=o-vote, amount=3`），通过 `ToolApprovalStore.approveWithQuorum` 依次写 `voter-a`（+1s）与 `voter-b`（+2s）两票（第二达到门槛 2）；真实 HTTP GET `/v1/runs/{runId}/approvals/apr_votes_page/votes?limit=1` 断言 200、只含 voter-a、`X-AgentX-Approval-Vote-Next-Cursor` 非空；用 cursor GET `limit=1&cursor=...` 断言只含 voter-b 且无该头；`cursor=not-a-cursor` 返回 400。投票断言后 `approvals.complete("apr_votes_page",true,Instant.now())` 使第三审批成为 EXECUTED，从而既有取消/脱敏检查成立；脱敏终止审批数由 2 改为 3。仅测试/文档无生产/API/DB 改动。默认 Maven **326/322/4 skipped**（`target/maven-test-v0208.log`）；Node/tsc 沿用 v0.207 **23/23**/0。
真实 PostgreSQL 16 首次 `-HostPort 55516` 失败：既有 `PersistenceRestartTest` 在 Windows 临时 SQLite `agentx-queue.db` 关闭时被占用导致 JUnit 扩展清理失败（非本次断言/生产失败，日志 `target/postgres-acceptance-v0208.log`）；同一代码重跑 `-HostPort 55517` 全量 **326/326**、`PostgreSQL acceptance passed`、容器已清理，日志 `target/postgres-acceptance-v0208-rerun.log`。

## 165. 真实浏览器 approvals 空页与非法 cursor 验收（已验证，v0.209）

`embed-sdk/acceptance/browser-host.html` 在既有 listApprovals 空数组断言后调用 `client.listApprovalsPage(started.runId,{limit:1})`，断言 `items` 为空数组且 `nextCursor===null`；再调 `listApprovalsPage(started.runId,{limit:1,cursor:'not-a-cursor'})` 捕获并断言 400 `invalid_request`；报告新增 `approvalsPageCursor=true`。仅验收无生产/API/DB 改动；临时服务/SQLite/loopback/CORS/profile finally 清理。
0.208 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0209-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_10b84dc8ffc744c6ab92321a53144a51`、`lastSequence=7`、`approvalLimitFiltered=true`、`approvalsPageCursor=true`。`target/browser-acceptance-v0209.log` 仅脚本保留的末 30 行片段，完整证据以 `-full.log` 为准。无 Java 改动：Maven 沿用 v0.208 **326/322/4 skipped**；Node/tsc 沿用 v0.207 **23/23**、tsc 0；PostgreSQL 16 v0.208 重跑 **326/326**（端口 55517）保持。

## 166. 审批投票 cursor 编解码边界测试（已验证，v0.210）

新增 `ApprovalVoteCursorTest`：`new ApprovalVoteCursor(2026-12-24T08:00:00Z,"voter:with:colons-ä")` encode→decode 相等；decode 拒绝 `"%%%"`、空串、错误版本 `v2:1000:dq`、仅两段 `v1:1000`；构造拒绝 null `decidedAt`、空 approver、161 字符 approver（上限 160）。仅测试/文档，无生产/API/DB 改动；新增 2 个 JUnit 测试方法，使默认 Maven 与 PostgreSQL 全量基线从 326 升为 **328**：默认 Maven **328 run / 324 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0210.log`），Node/tsc 沿用 v0.207 **23/23**、tsc 0；真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55518` **328 run / 328 pass / 0 skipped**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0210.log`。

## 167. 单个审批详情 GET 与 SDK getApproval（已验证，v0.211）

`ToolApprovalService.get(Principal,runId,approvalId)` 先 `requireViewableRun`（run owner 或同 tenant/workspace/agent 的 approver；未知/越权 run 404），再 `approvals.findById` 且 `runId` 必须匹配，否则统一 `404 not_found`。`ApprovalController` 新增 `GET /v1/runs/{runId}/approvals/{approvalId}`，用既有 `view(...)` 映射返回单个 `ToolApprovalView`（参数保留/approval count/required 同 list）；无新响应头/字段/事件。SDK `getApproval(runId,approvalId)` 只调用该公开路径并返回 `ToolApprovalView`；`.d.mts`/README 同步。无 schema/迁移。测试扩展 `ToolApprovalApiTest`（owner GET 单条 approvalId/status/amount、bob 越权 404、未知 approval 404）与 SDK mock（getApproval 路径、Authorization、返回视图）。默认 Maven **328/324/4 skipped**（`target/maven-test-v0211.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0211-*.log`）；真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55519` 全量 **328/328**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0211.log`。

## 168. 审批详情 GET 的 PENDING 归一化修复（已验证，v0.212）

发现 v0.211 的 `ToolApprovalService.get(Principal,runId,approvalId)` 未像 list 那样先把非 RUNNING run 的 PENDING 归一化为 CANCELLED，会直接返回过期 pending。v0.212 抽取私有 `normalizePendingForNonRunning(AgentRun run)`（仅非 RUNNING 时对 `approvals.findByRun` 的 PENDING 调 `approvals.cancel(id, clock.instant())`）；`list(...)` 与 `get(Principal,...)` 均先取 run（get 经 `requireViewableRun`）再调用 helper；get 继续按 approvalId/runId 归属过滤，未知/越权 404。不改 `decide`/投票/quorum/审批事件/参数保留/路由/schema。`ToolApprovalApiTest` 在 cancel run 后、调用 list 归一化之前先 GET `/apr_api_2` 单条，断言 200 且 `status=cancelled`、非 pending；既有 list/脱敏断言通过。默认 Maven **328/324/4 skipped**（`target/maven-test-v0212.log`）；无 SDK 改动，Node/tsc 沿用 v0.207 **23/23**/0。真实 PostgreSQL 16 首次 `-HostPort 55520` 因既有 `PersistenceRestartTest` 临时 SQLite `agentx-queue.db` Windows 清理占用失败（`target/postgres-acceptance-v0212.log`，非本次断言）；重跑 `-HostPort 55521` 全量 **328/328**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0212-rerun.log`。

## 169. RunWorker.stop 等待 dispatcher 终止（已验证，v0.213）

多次 PostgreSQL 全量验收（v0.208 端口 55516、v0.212 端口 55520）都在既有 `PersistenceRestartTest` 出现同一间歇性失败：JUnit `@TempDir` 清理 `agentx-queue.db` 时 Windows 报文件仍被占用（非业务断言失败）。调查发现 `RunWorker.stop` 仅 `dispatcher.shutdownNow()` 并等待 `executors`，未等待使用 20ms 调度轮询且持有 SQLite 连接的 dispatcher 线程；Spring 随即关闭数据源时文件句柄可能晚释放。
`RunWorker.stop` 现在在 `dispatcher.shutdownNow()`、`executors.shutdown()` 后先 `dispatcher.awaitTermination(5, TimeUnit.SECONDS)`（超时再次 shutdownNow），再执行原有 `executors.awaitTermination(5, TimeUnit.SECONDS)`/超时 shutdownNow；`InterruptedException` 仍重新设置中断并 shutdownNow。仅关闭顺序/等待改动，不改变轮询/租约 fencing/并发/取消/API/schema/事件。默认 Maven **328/324/4 skipped**（`target/maven-test-v0213.log`）；Node/tsc 沿用 v0.207 **23/23**/0；真实 PostgreSQL 16 连续两轮端口 55522（`target/postgres-acceptance-v0213.log`）与 55523（`target/postgres-acceptance-v0213-rerun.log`）均 **328/328**、`PostgreSQL acceptance passed`、容器清理。

## 170. RunWorker stop 等待 dispatcher 的确定性测试（已验证，v0.214）

新增 `RunWorkerStopTest`（同包 `com.agentx.platform.server.worker`）：用 `java.lang.reflect.Proxy` 包装 `InMemoryRunStore` 拦截 `failExpiredRuns`：countDown `entered` 后在最多 2 秒内循环 `release.await(50ms)` 并忽略 `InterruptedException`（模拟持 SQLite/不可中断的进行中 poll），其他方法委托真实 store；真实 `SessionService`/`InMemorySessionRepository`、空 Flux `AgentRuntime`、`Clock.systemUTC()` 构造 `RunService`；`RunWorker(slots=new WorkerSlots(1,1), poll=20ms, lease=1000ms)`。`worker.onReady()` 后断言 entered；用另一线程提交 `worker::stop`，sleep 150ms 断言 `stopped.isDone()` 为 false；release 后 `get(6s)` 成功；finally release + stopper.shutdownNow。未引入 Mockito（本地仓库有但项目 classpath 没有，首版尝试编译失败后改用 JDK 代理）。仅测试/文档，无生产/API/schema 改动；新增 1 个 JUnit 方法使默认 Maven 基线 **329 run / 325 pass / 4 skipped**（`target/maven-test-v0214.log`）；Node/tsc 沿用 v0.207 **23/23**/0；真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55524` 全量 **329/329**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0214.log`。

## 171. 真实浏览器单个审批详情缺失 404 验收（已验证，v0.215）

`embed-sdk/acceptance/browser-host.html` 在 approvals page / invalid cursor 断言后调用 `client.getApproval(started.runId,'apr_missing_browser')`，捕获并断言 `error.status===404`、`error.code==='not_found'`；报告新增 `approvalDetailMissing404=true`。仅验收无生产/API/DB 改动，临时服务/SQLite/loopback/CORS/profile finally 清理。
0.214 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0215-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_9050a03be1cf4d49879061eaeebb93ec`、`chatRun=run_628074003064430a92176ebd05869ebd`、`iframeRun=run_ec829ca392be48669ff0110a51f5e49e`、`lastSequence=7`、`approvalsPageCursor=true`、`approvalDetailMissing404=true`。`target/browser-acceptance-v0215.log` 仅脚本末 30 行片段。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；Node/tsc 沿用 v0.207 **23/23**、tsc 0；PostgreSQL 16 v0.214 **329/329**（端口 55524）保持。

## 172. 同 scope approver 审批详情读取验收（已验证，v0.216）

扩展 `ToolApprovalApiTest`：`tokens.issue("tenant-approval","workspace-1","carol","agent-1",60,List.of("approver"))` 得到同 scope approver token；`GET /v1/runs/{runId}/approvals/apr_api_1` 断言 200、approvalId 正确并返回 arguments（amount=42）；保留 bob（无 approver）详情 404。仅测试/文档，无生产/API/DB/schema 改动。默认 Maven **329/325/4 skipped**（`target/maven-test-v0216.log`）；Node/tsc 沿用 v0.207 **23/23**/0；真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55525` 全量 **329/329**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0216.log`。

## 173. 嵌入 SDK 事件自动翻页迭代器（已验证，v0.217）

`AgentXEmbedClient.iterateEvents(runId,{after,type,pageSize=100}={})` 为 async generator：`cursor=after`；循环 `await this.listEventsPage(runId,{after:cursor,type,limit:pageSize})`；逐条 `yield page.items`；`page.nextAfter === null` return；若已有 cursor 且 `nextAfter <= cursor` 抛固定 `Event pagination cursor did not advance` 防无限循环；不重试/不缓存 token/不绕过 scope/limit 校验。`.d.mts` 声明 `AsyncGenerator<RunEvent,void,void>`，embed-sdk README 同步，无服务端/schema/事件改动。Node 扩展现有 events 用例（SDK 仍 10，Node 仍 23）：mock `limit=2` 首屏 seq1/2 + nextAfter=2，`after=2&limit=2` 返回 seq3 无头；断言 `iterateEvents(...,{pageSize:2})` 产出 [1,2,3] 且两次请求 path/Auth 正确。Node **23/23**、tsc strict NodeNext exit 0，日志 `target/node-v0217-*.log`。无 Java 改动：默认 Maven 沿用 v0.214 **329/325/4 skipped**，PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 174. 真实浏览器 iterateEvents 自动翻页验收（已验证，v0.218）

`browser-host.html` 在既有 `listEventsPage` 断言后，使用 `for await (const event of client.iterateEvents(started.runId,{pageSize:2}))` 收集全部事件，断言长度、sequence、type 逐项与完整 `listEvents` 结果一致；报告新增 `eventsAutoPaginated=true`。0.217 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0218-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_0d718247fa7b4d279d65969d26dee72e`、`chatRun=run_1e3000de7aa7431db290764c2a9d00c7`、`iframeRun=run_9a0e1b33e0ff40159fb6869137cbbef1`、`lastSequence=7`、`eventsPageCursor=true`、`eventsAutoPaginated=true`。`target/browser-acceptance-v0218.log` 仅末 30 行片段；无生产/API/DB 改动，临时服务/SQLite/loopback/CORS/profile finally 清理。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**、Node/tsc 沿用 v0.217 **23/23** 与 tsc 0、PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 175. 嵌入 SDK 审批与审批投票自动翻页迭代器（已验证，v0.219）

`AgentXEmbedClient` 新增 `async *iterateApprovals(runId,{status,toolName,cursor,pageSize=100}={})`：循环 `listApprovalsPage(runId,{status,toolName,limit:pageSize,cursor:next})` 逐条 yield，`nextCursor===null` return；已有 cursor 且 `nextCursor===cursor` 抛 `Approval pagination cursor did not advance`。新增 `async *iterateApprovalVotes(runId,approvalId,{cursor,pageSize=100}={})`：循环 `listApprovalVotesPage(...)`，未前进抛 `Approval vote pagination cursor did not advance`。不重试/不缓存 token/不绕过服务端验证；`.d.mts` 声明 `AsyncGenerator<ToolApprovalView,...>`/`AsyncGenerator<ApprovalVoteView,...>`，embed-sdk README 同步；无服务端/API/schema 改动。Node 扩展现有 approvals mock（SDK 10/总 23）：审批 pageSize=2 首屏 apr_1/apr_2 + cur_run_2，二屏 apr_3 无头，断言三条 id 与两次 query；投票 pageSize=2 首屏 approver-1/2 + vote_next_2，二屏 approver-3 无头，断言 id 与 query。Node **23/23**、tsc strict NodeNext exit 0，日志 `target/node-v0219-*.log`。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**，PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 176. 嵌入 SDK 会话与 run 列表自动翻页迭代器（已验证，v0.220）

`AgentXEmbedClient` 新增 `async *iterateSessions({title,updatedAfter,updatedBefore,cursor,pageSize=50}={})`：循环 `listSessions` 透传过滤并逐条 yield，`nextCursor===null` return；已有 cursor 且 `nextCursor===cursor` 抛 `Session pagination cursor did not advance`。新增 `async *iterateRuns(sessionId,{status,createdAfter,createdBefore,cursor,pageSize=50}={})` 与 `async *iterateOwnedRuns({...same filters,pageSize=50}={})`：循环对应 list 方法，未前进抛 `Run pagination cursor did not advance`。不重试/不缓存 token/不绕过服务端 scope/status/time/limit/cursor；`.d.mts` 声明 `AsyncGenerator<SessionView,...>`/`AsyncGenerator<RunView,...>`，embed-sdk README 同步；无服务端/API/schema 改动。
新增 Node 测试（SDK 11、Node 总 **24**）：mock 三页（pageSize=2）覆盖 sessions、session runs、owned runs；断言收集 id 序列、两次 query 与过滤（title=Report、status=failed/succeeded）及每次 Authorization。Node **24/24**、tsc strict NodeNext exit 0，日志 `target/node-v0220-*.log`。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 177. 嵌入 SDK 待审批队列与审计列表自动翻页迭代器（已验证，v0.221）

`AgentXEmbedClient` 新增 `async *iteratePendingApprovals({toolName,externalUserId,cursor,pageSize=50}={})`：循环 `listPendingApprovals` 透传过滤，`nextCursor===null` return；已有 cursor 且未前进抛 `Approval pagination cursor did not advance`。新增 `async *iterateAuditToolCalls({runId,externalUserId,toolName,eventType,from,to,cursor,pageSize=100}={})`：循环 `listAuditToolCalls`，未前进抛 `Audit pagination cursor did not advance`。不重试/不缓存 token/不绕过角色、scope、过滤、cursor；`.d.mts` 声明 `AsyncGenerator<ToolApprovalView,...>`/`AsyncGenerator<ToolCallAuditView,...>`，embed-sdk README 同步；无服务端/API/schema 改动。
扩展现有 Node mock（SDK 11、Node 总 24）：pending approvals pageSize=2 首屏 apr_2/apr_3 + pending_next_2，二屏 apr_4 无头，断言 id 与 query `?limit=2&toolName=create_refund&externalUserId=alice`/`...&cursor=pending_next_2`；audit pageSize=2 首屏 call_1/call_2 + audit_next_2，二屏 call_3 无头，断言 id/query `?limit=2&runId=run_1&eventType=tool.call.started`/`...&cursor=audit_next_2` 与 Auth。Node **24/24**、tsc strict NodeNext exit 0，日志 `target/node-v0221-*.log`。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**，PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 178. 分页迭代器 cursor 未前进保护测试（已验证，v0.222）

新增 Node 测试 `pagination iterators reject cursors that do not advance`：mock server 对每个分页路径返回一条 item 和与请求相同的 next cursor（events 用 after=3 / header `X-AgentX-Run-Event-Next-After: 3`）；依次消费 `iterateEvents`、`iterateApprovals`、`iterateApprovalVotes`、`iterateSessions`、`iterateRuns`、`iterateOwnedRuns`、`iteratePendingApprovals`、`iterateAuditToolCalls`，断言抛对应固定 `... pagination cursor did not advance` 错误；断言总共只发 8 次请求（每个迭代器一次）以防重复循环。仅测试/文档，无 SDK 行为/服务端/API/schema 改动；SDK 测试 12，Node 总 **25**。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0222-*.log`；无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**，PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 179. 真实浏览器会话与 run 自动翻页验收（已验证，v0.223）

`browser-host.html` 在 iframe 结束后调用 pageSize=1 的 `iterateSessions`、`iterateRuns(session.sessionId)`、`iterateOwnedRuns`，分别断言至少 2 条（初始 SDK session+chat session；初始 SDK run+iframe 复用 session 的 run；多个 owned runs），并逐一比较 id 顺序/数量等于对应的完整 `listSessions({limit:50})`、`listRuns(session.sessionId,{limit:50})`、`listOwnedRuns({limit:50})`。报告新增 `sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。
0.222 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0223-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_f12b623738dd48c2b9698e45b21d479e`、`chatRun=run_a4dfb8fa2bdd4e9991d3b4b4b9f1660f`、`iframeRun=run_0b747c262b0e49a79a8a69d1b7edc6b2`、`lastSequence=7`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。`target/browser-acceptance-v0223.log` 仅末 30 行片段；无生产/API/DB 改动。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；Node/tsc 沿用 v0.222 **25/25**/0；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 180. SDK 不透明 cursor 多页循环保护（已验证，v0.224）

`agentx-embed.mjs` 新增共享 `async function* iterateCursorPages(loadPage,cursor,stalledMessage)`：用 Set 记录初始 cursor（若有）与每页 `nextCursor`；`nextCursor===null` return；若已在 Set 中抛调用方传入的固定 `... pagination cursor did not advance`；否则加入 Set 继续。7 个 opaque cursor 迭代器（iterateApprovals/iterateApprovalVotes/iterateSessions/iterateRuns/iterateOwnedRuns/iteratePendingApprovals/iterateAuditToolCalls）改用 `yield*` helper；参数/过滤/pageSize 默认/错误文案/d.mts 不变，iterateEvents 继续数值 `nextAfter<=cursor` 严格递增保护。
扩展现有 Node guard 测试：先验证 8 个相同 cursor 各发 1 次共 8 次请求并抛错；再切换 sessions mock 为 `cycle-a`→`cycle-b`→`cycle-a`，断言 `iterateSessions({cursor:'cycle-a'})` 在第 2 次请求后抛 `Session pagination cursor did not advance`。Node 总测试仍 25、Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0224-*.log`。0.223 JAR 真实浏览器复验 exit 0，完整输出 `target/browser-acceptance-v0224-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_3be08c50e95c410aa11e18b7d0b0bccf`、`chatRun=run_76736ce6b75a4fe28d66efa9432893e9`、`iframeRun=run_f5bacdf9ef934617884cf24e8bef194a`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。

## 181. 当前树 Maven/PostgreSQL 基线重验（已验证，v0.225）

v0.215–v0.224 多轮纯 SDK/测试/文档增量后重新验证当前树（Java 源文件自 v0.214 未变）：默认 Maven 全量 `target/maven-test-v0225.log` **329 run / 325 pass / 0 failures / 0 errors / 4 skipped**；真实 PostgreSQL 16 `verify-postgres.ps1 -HostPort 55526` 全量 **329/329**、`PostgreSQL acceptance passed`、一次性容器清理（`target/postgres-acceptance-v0225.log`）。SDK 侧沿用 v0.224：Node **25/25**、tsc strict NodeNext exit 0、真实浏览器 `target/browser-acceptance-v0224-full.log` exit 0。无新源码改动，仅当前树基线重验。

## 182. SDK 事件 cursor 数值合法性校验（已验证，v0.226）

`iterateEvents` 在 `page.nextAfter !== null` 后要求 `Number.isSafeInteger(nextAfter)` 且 `nextAfter >= 0`，已有 after 时还须严格 `nextAfter > cursor`；否则抛既有固定 `Event pagination cursor did not advance`，不更新 cursor/不继续请求。选项/正常翻页/错误文案/d.mts/服务端响应头不变；opaque 迭代器仍用 ADR 0224 已见 Set。扩展现有 Node guard 测试（Node 总 25）：mock events 响应头改为 `not-a-number`，调 `iterateEvents('run_1',{after:0,pageSize:1})` 断言抛固定错误且期间只发 1 次请求。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0226-*.log`；0.225 JAR 真实浏览器 smoke 复验 exit 0，完整输出 `target/browser-acceptance-v0226-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_c813514f48974ece8074327cd0a7689b`、`chatRun=run_3a0f5bae88a74df4bc4b3ca1f7de2180`、`iframeRun=run_67523a1c840443069ec34130b80730ee`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 183. listEventsPage 边界 cursor 数值校验（已验证，v0.227）

v0.226 只在 `iterateEvents` 内校验，直接调用 `listEventsPage` 仍可能拿到 `nextAfter: NaN`。v0.227 将 `X-AgentX-Run-Event-Next-After` 的非负安全整数校验前移到 `listEventsPage`：不合法即抛既有固定 `Event pagination cursor did not advance`，不返回 NaN cursor；`iterateEvents` 保留已有 after 时 `nextAfter > cursor` 严格递增校验（移除重复整数检查）。选项/响应头/错误文案/d.mts 不变。
Node guard 测试补充直接 `client.listEventsPage('run_1',{after:0,limit:1})` 对畸形 `not-a-number` 头抛错且只发 1 次请求；原 `iterateEvents` 断言保留并仍只发 1 次。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0227-*.log`。0.225 JAR 真实浏览器复验 exit 0，完整输出 `target/browser-acceptance-v0227-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_1c457eaacf8d41cfadb2f729efae21c9`、`chatRun=run_6cf8b84079754c53a0d507e01eece4f7`、`iframeRun=run_9be5c02943014a3aa65f4721c89277d3`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 184. Windows Edge 与 Chrome 双浏览器 smoke（已验证，v0.228）

此前默认只选第一个可用浏览器且日志只有 `browser=headless-windows`。`scripts/verify-browser-embed-acceptance.ps1` 现将 `BrowserPath` 文件名（无扩展名）写入 `AGENTX_BROWSER_NAME`，`embed-sdk/acceptance/browser-host.mjs` 输出 `browserName=<name>`（不输出路径/token）。分别以 `-BrowserPath` 显式指定本机 Edge 与 Chrome 运行完整真实无头验收（SDK session/run/SSE/events/审批、agentx-chat、iframe、pageSize=1 列表迭代），两浏览器均 exit 0。
Microsoft Edge 159.0.4402.78：`target/browser-acceptance-v0228-edge-full.log`，`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_eb7d5984dca7474694c0e9ecb2f39c9b`、`chatRun=run_65fb30a4ffed429bb409e101244e7968`、`iframeRun=run_fc098d574388419395310dbd7da9e88f`、`lastSequence=7`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。Google Chrome 159.0.8154.113：`target/browser-acceptance-v0228-chrome-full.log`，`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_9d16783c340949bc86186bee2292117d`、`chatRun=run_21905c0e9ba948a888e1ba33a6a7aeb8`、`iframeRun=run_d6ec6fa6258141f4a5763c722d8aed84`、`lastSequence=7`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。使用 0.225 JAR、Windows 无头、临时 SQLite/CORS/profile 清理。仅验收脚本/输出/文档；无 Java/SDK 行为改动：Node 沿用 v0.227 **25/25**/tsc0、Maven 沿用 v0.225 **329/325/4 skipped**、PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。范围仍仅 Windows 桌面 Chromium 两浏览器，不代表 Firefox/Safari/移动端、严格 sandbox/CSP 或完整可访问性。

## 185. README 当前边界同步（已验证，v0.229）

核对 `WebCorsConfiguration` 实际暴露的 6 个头后更新 README 当前边界：补 `X-AgentX-Audit-Next-Cursor`（v0.20）、`X-AgentX-Approval-Next-Cursor`（v0.22）、`X-AgentX-Session-Next-Cursor`（v0.73）、`X-AgentX-Run-Next-Cursor`（v0.80）、`X-AgentX-Run-Event-Next-After`（v0.204）、`X-AgentX-Approval-Vote-Next-Cursor`（v0.207），仍不使用 `*`、不开放 admin header/credentials。嵌入体验边界补 `getApproval`（v0.211）、8 个自动翻页迭代器（v0.217–v0.221）、cursor 循环/数值校验（v0.224/0.226/0.227），并改为准确陈述：Windows Edge 159 + Chrome 159 双浏览器 smoke 已通过（含 a11ySemantics 与 CDP AX tree 基础检查），仍无 Firefox/Safari/移动端、严格 iframe sandbox/CSP、完整 UI 皮肤/审批面板或完整可访问性验收。仅 README/文档/版本；无代码/测试/API/DB 改动，沿用 v0.227 Node **25/25**/tsc 0、v0.225 Maven **329/325/4 skipped**、PostgreSQL 16 **329/329**（端口 55526）与 v0.228 双浏览器日志。

## 186. waitForRun 向 getRun 传递 AbortSignal（已验证，v0.230）

`waitForRun` 原有 signal 只作用于轮询间 delay；`getRun(runId)` 没有 signal，取消不能中止在途的 GET。新签名 `getRun(runId,{signal}={})` 将 signal 传入 `request(...)` → fetch；`waitForRun` 每次轮询调用 `this.getRun(runId,{signal})`，与 delay 共用同一 signal，超时 `wait_timeout` 行为不变；`.d.mts` 同步 `getRun(runId: string, options?: { signal?: AbortSignal }): Promise<RunView>`。
Node 扩展现有 waitForRun 用例（总 25 不变）：自定义 fetch 记录 `init.signal` 并等待 abort；断言其等于传入 controller.signal，调用 controller.abort() 后 `waitForRun` 以 `error.name==='AbortError'` 拒绝。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0230-*.log`。0.225 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0230-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_43452dd363254c2c897502dc6b78b90d`、`chatRun=run_266e2619263949399de188ab6cf17309`、`iframeRun=run_0804d751f5e045d39fc3774b87f4417a`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 187. 事件列表与分页迭代 AbortSignal（已验证，v0.231）

`listEvents(runId,{after,type,limit,signal}={})` 将 signal 传入 `request(...)`；`listEventsPage(...)` 传入 `requestWithMeta(...)`，返回结构/cursor 校验不变。`iterateEvents(...{signal})` 每轮发请求前 `signal?.throwIfAborted()`，并把 signal 传给 `listEventsPage`；取消沿用标准 AbortSignal/AbortError。`.d.mts` 对三者补 `signal?: AbortSignal`；其他 list/迭代器 signal 不在本次范围。
Node 事件用例补充（总 25 不变）：预中止 `iterateEvents` 不发 fetch 并以 AbortError 拒绝；自定义 fetch 记录 `init.signal` 并等待 abort，断言等于 controller.signal，`listEventsPage` 在途以 AbortError 拒绝；`listEvents(...,{signal})` 传 signal 且仍解析 JSON。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0231-*.log`。0.225 JAR Edge 真实浏览器复验 exit 0，`target/browser-acceptance-v0231-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_2dd45e42197944898f9fc7f4af661f1c`、`chatRun=run_31c1c0a10a4a444c9c55133752e40645`、`iframeRun=run_a8ef8545311d4998ad4184739a5c58b6`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 188. 其余 SDK 列表与迭代器 AbortSignal（已验证，v0.232）

列表/page 方法 `listSessions`、`listRuns`、`listOwnedRuns`、`listApprovals`、`listApprovalsPage`、`listApprovalVotes`、`listApprovalVotesPage`、`listAuditToolCalls`、`listPendingApprovals` 接受 `signal` 并透传 `request`/`requestWithMeta`→fetch。对应 7 个 opaque cursor 迭代器（iterateSessions/Runs/OwnedRuns/Approvals/ApprovalVotes/AuditToolCalls/PendingApprovals）接受 `signal`、传给 list 调用并作为第 4 参传给共享 `iterateCursorPages`；helper 每轮 `loadPage` 前 `signal?.throwIfAborted()`。过滤/pageSize/cursor 与错误行为不变，事件迭代器沿用 v0.231 标准 AbortSignal 语义。`.d.mts` 在以上 options 补 `signal?: AbortSignal`，README 同步；未给单对象/OAuth/配额/汇总/导出/交付方法加 signal。
Node 扩展（总 25 不变）：预中止 `iterateApprovals` 不发 fetch 并以 AbortError 拒绝；自定义 fetch 记录 `listSessions` 的 `init.signal` 并等待 abort，断言等于 controller.signal、在途请求以 AbortError 拒绝且只 1 次。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0232-*.log`。0.225 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0232-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_a7152022447f4097bf214bcf0a9cce7d`、`chatRun=run_d79b88c301d546ffbf4959d4bf750836`、`iframeRun=run_a81910e953584f8cb1435832f56f5251`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 189. Chrome 当前树 AbortSignal 回归（已验证，v0.233）

v0.230–v0.232 修改 SDK signal 传播/迭代器取消后仅 Edge 复验；本次使用当前 v0.232 SDK/验收页和 0.225.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器），无源码/测试/配置改动。结果 `BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_3a6f5efcb0114e0cadd0e39747a31a42`、`chatRun=run_2c4d518440004e6a8842132afb6758d3`、`iframeRun=run_16f160949b61451086849c2e3d3be264`，exit 0；完整日志 `target/browser-acceptance-v0233-chrome-full.log`。与 Edge v0.232 复验 `target/browser-acceptance-v0232-full.log` 共同覆盖两浏览器。无 Java/SDK/测试改动：Node 沿用 v0.232 **25/25**/tsc 0、Maven 沿用 v0.225 **329/325/4 skipped**、PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 190. 其余 SDK 读取方法 AbortSignal（已验证，v0.234）

新增 `signal`：`getSession(sessionId,{signal}={})`、`getApproval(runId,approvalId,{signal}={})`、`getCurrentLimits({signal}={})`、`listUserConnections({signal}={})`、`summarizeAuditToolCalls({...,signal})`、`exportAuditToolCalls({...,signal})`（直接在 `this.fetch(...init)` 加 signal）。返回结构/URL/鉴权/错误处理不变；`.d.mts`/README 同步。未改 start/rename/cancel/审批决定/OAuth 授权完成/撤销/audit deliver 等写请求。
Node 事件用例追加（总 25 不变）：自定义 fetch 捕获 `init.signal` 并返回 200 `{}`，依次调用上述 6 个方法，断言捕获 6 次且全部等于同一 controller.signal，`exportAuditToolCalls` 文本正常返回。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0234-*.log`。0.225 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0234-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_f5173d17e8f249daabb91696ad6de6dd`、`chatRun=run_3022189c33d74f6da050bb0fab3a09b1`、`iframeRun=run_eca144bd0de2451a9cfb23ef3a3bbac8`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 191. SDK 写请求 AbortSignal 覆盖（已验证，v0.235）

新增可选 `signal` 并透传到 `request`/`requestWithMeta`/fetch：`createSession({title,context,signal})`、`renameSession(sessionId,title,{signal})`、`startRun(sessionId,message,{idempotencyKey,signal})`、`cancelRun(runId,{signal})`、`startUserAuthorization(provider,{signal})`、`completeUserAuthorization(provider,{state,code,signal})`、`revokeUserConnection(provider,{signal})`、`deliverAuditToolCalls({...,signal})`、`approve/reject(runId,approvalId,{reason,signal})`、`decideBatch(decisions,{signal})`。只改变可选参数/透传，不改变 URL、body、鉴权、幂等键、审批/权限/服务端状态语义；客户端 abort 仅中止本地 fetch，不能撤销已发送的写请求；`.d.mts`/README 同步，Chat 现有调用不带 signal 行为不变。
Node 事件用例追加（总 25 不变）：自定义 fetch 返回 200 `{}` 捕获 `init.signal`，依次调用 11 个方法，断言捕获 11 次且均等于同一 controller.signal。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0235-*.log`。0.225 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0235-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_4adff667fec345eab858ab1f880abddb`、`chatRun=run_019fb13826bd4a5a8d2d245bcdcc8f1a`、`iframeRun=run_4e5bda4f6f734e76a97413bbf68defe1`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 192. 当前树 Maven 与 0.235 JAR 浏览器复验（已验证，v0.236）

v0.226–v0.235 仅 SDK 取消语义/文档改动，但父 POM/8 个模块版本已推进到 0.235。当前树运行 `mvn -s target\local-build-settings.xml test`（默认 profile）：**329 run / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0236.log`；`mvn -s target\local-build-settings.xml -DskipTests package` BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.235.0-SNAPSHOT.jar`（58,621,372 bytes），日志 `target/build-v0236.log`。
以该 0.235 JAR 运行 Edge 159 真实无头浏览器 smoke（当前 v0.235 SDK/验收页），exit 0：`target/browser-acceptance-v0236-full.log`，`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_2f143838e6fa451bb8b509d9e59792c2`、`chatRun=run_d7374ef14548427c8fab9d46ab0382a0`、`iframeRun=run_55e3a68d2d634200948302c3484ebcb9`。本轮不改代码/测试；Node 沿用 v0.235 **25/25**/tsc 0；PostgreSQL 16 基线仍沿用 v0.225 **329/329**（端口 55526，本轮未重跑 PG）；4 个 skipped 是既有 PostgreSQL profile 跳过，不能消除。

## 193. Chat 初始请求 AbortSignal 传播（已验证，v0.237）

`<agentx-chat>.sendMessage` 现在在 `client.createSession({title, signal: controller.signal})` 与 `client.startRun(..., {idempotencyKey, signal: controller.signal})` 传递与既有 `streamRun`/`waitForRun` 相同的 controller.signal；disconnectedCallback/newSession 等触发 abort 时也中止初始网络等待。不改变重试/自动取消/服务端运行取消/显式 `cancel()` 语义；abort 仅是本地 fetch 取消信号，不能撤销服务端已接受动作。
chat Node 测试 fake transport 记录 `init.signal`；既有首次发送用例追加断言（总 25 不变）：createSession 的 signal 是 AbortSignal，除后来 rename 请求外全部消息请求的 signal 严格等于 createSession 的 signal（≥4 次）。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0237-*.log`。0.235 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0237-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_44ed5487b8a24037971b32880fdab5ea`、`chatRun=run_a075fa4193f444c4924f0055a483ad5f`、`iframeRun=run_fcee7f0d734d47f29a28a131b117a0d8`。无 Java 改动：Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 194. Chat Stop 按钮与 runId 生命周期修复（已验证，v0.238）

原 `sendMessage` 未在新消息开始时清空 `_runId`，`_setBusy(true)` 只要 busy 就启用 Stop：新消息的 createSession/startRun 尚未返回时点击 Stop 可能用上一条 runId 调 `cancelRun`；首条消息时 `_runId=null` 则 Stop 可见但调用无作用。现 `sendMessage` 开始新发送前 `this._runId=null`；`_setBusy(busy)` 中 `this._cancel.disabled = !busy || !this._runId`；`startRun` 成功设置 `_runId` 后立刻 `_cancel.disabled=false`。因此 Stop 只在当前 runId 已知且发送中可用。不改变显式 `cancel()` 语义或服务端状态机；不增加自动取消/重试。
chat Node 测试扩展（总 25 不变）：首次发送后立即断言 `runId===null` 且 Stop disabled；Escape 取消用例先 `_runId=null/_setBusy(true)` 断言 disabled 且 `cancel()` 返回 null，再设置 runId 并 `_setBusy(true)` 断言 enabled 后继续既有取消断言。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0238-*.log`。0.235 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0238-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_bb77209061124322bc2611dabab42cf2`、`chatRun=run_9516cc2b1c7541a8a0580f7d8f2ca198`、`iframeRun=run_c4fbdbd64cdf4e21924b0287dd92d83c`。无 Java 改动：Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 195. Chrome Chat 取消/Stop 回归（已验证，v0.239）

v0.237–v0.238 修改 `<agentx-chat>` 的初始请求 AbortSignal 传播与 Stop 按钮状态后，使用当前 v0.238 组件/验收页和 0.235.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK、审批、聊天发送/完成/事件/气泡、iframe、列表迭代器），无源码/测试/配置改动。Chrome 日志 `target/browser-acceptance-v0239-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_22e95a814a704873a742920e3c74761b`、`chatRun=run_5a6e06b6632c4bfb9a718ef18b792f74`、`iframeRun=run_626e5ced9c6e4a82965fbe29e69d8e13`；exit 0。与 Edge v0.238 复验 `target/browser-acceptance-v0238-full.log` 共同覆盖双浏览器。无 Java/SDK/测试改动：Node 沿用 v0.238 **25/25**/tsc 0；Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。

## 196. SDK 取消契约文档汇总（已验证，v0.240）

embed-sdk README 在 API 前新增“取消与 AbortSignal（v0.230–v0.238）”总览，汇总所有公开网络方法接受可选 `signal` 并透传 fetch、`waitForRun` 轮询/`<agentx-chat>` 一次发送全链路共用同一 signal、迭代器每轮请求前 `throwIfAborted`、仅取消客户端等待不能撤销服务端已接受动作、不自动重试/重连，以及 Chat 新消息清空旧 runId/当前 startRun 返回前 Stop 禁用/可用后 Stop 调用服务端 cancelRun。README 当前边界补 v0.230–v0.235 全网络方法 signal、v0.237–v0.238 Chat 行为与 v0.228/v0.233/v0.239 双浏览器 smoke 现状。仅文档/版本，按 mjs 公开方法清单核对，无代码/测试/API/DB 改动；沿用 v0.238 Node **25/25**/tsc 0、v0.236 当前树 Maven **329/325/4 skipped**、PostgreSQL 16 v0.225 **329/329**（端口 55526）及 v0.238 Edge/v0.239 Chrome 日志。

## 197. 当前树 PostgreSQL 16 实库复验（已验证，v0.241）

最近一次 PostgreSQL 16 全量验收为 v0.225；v0.226–v0.240 修改 SDK 取消语义/Chat/文档并推进 POM 后未重跑实库。当前 v0.240 树运行：
```powershell
.\scripts\verify-postgres.ps1 -HostPort 55526 -MavenRepoLocal 'target\build-m2'
```
日志 `target/postgres-acceptance-v0241.log`：**329 run / 0 failures / 0 errors / 0 skipped**，`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55526/agentx_test`；脚本清理一次性 `agentx-pg-verify` 容器，`docker ps` 确认无残留。本轮不改代码/测试/迁移/配置；默认 SQLite Maven 基线沿用 v0.236 当前树 **329/325/4 skipped**；Node 沿用 v0.238 **25/25**/tsc 0；真实浏览器沿用 v0.238 Edge/v0.239 Chrome 日志。该实库验收仍是当前树回归，不改变真实外部 MCP/业务系统阻塞状态。

## 198. SDK 空 opaque cursor 拒绝（已验证，v0.242）

共享 `iterateCursorPages` 原来只在 `nextCursor === null` 结束；空字符串会继续把空 `cursor=` 发到下一请求。现 `nextCursor !== null` 后要求 `typeof === 'string'` 且 `length > 0`，否则立即抛对应既有 `Session/Run/Approval/Approval vote/Audit pagination cursor did not advance`；非空继续原有 seen Set 循环检测。`null` 仍是唯一正常末页标记；无服务端/API/DB 改动。
Node guard 测试（总 25 不变）末段设置 sessions mock 返回空 `X-AgentX-Session-Next-Cursor`，调用 `iterateSessions({pageSize:1})` 断言固定文案且期间只发 1 次请求；先关闭 cycle mock 模式保证独立。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0242-*.log`。0.235 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0242-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_ec33de8c571a4098b9417236d240cf66`、`chatRun=run_7f3fadde0fa44ba6aa57d2a0847585b4`、`iframeRun=run_250999e792b341aba43ca11ed34b3e3c`。无 Java 改动：默认 Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。

## 199. SDK 事件 cursor ASCII 数字格式校验（已验证，v0.243）

v0.226/v0.227 使用 `Number(rawNextAfter)` 后校验 safe integer/非负，仍接受空字符串/纯空白（转成 0）、`1e2`、`0x10`、`+1`、`1.0` 等非规范表示。现 `listEventsPage`：原始头为 null → nextAfter=null；否则必须匹配 `/^\d+$/` 才 `Number(...)`，不匹配直接非法并抛既有 `Event pagination cursor did not advance`；随后保留 `Number.isSafeInteger` 且非负校验，`iterateEvents` 保留严格递增。合法服务端十进制 sequence 行为不变；无服务端/API/DB 改动。
Node guard 测试扩展（总 25 不变）：把 `malformedEvents` 布尔改为可配置 `malformedEventCursor` 头值，遍历 `not-a-number`、空字符串、纯空白、`1e2`、`-1`、`1.5`、`9007199254740992`；对每个值分别断言 `listEventsPage` 与 `iterateEvents` 抛固定错误且各只发 1 次请求。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0243-*.log`。0.235 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0243-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_162988a085494654a2b5b49df71a443b`、`chatRun=run_ee4e0df28df94289af485c7b8385242d`、`iframeRun=run_30f0812a9376439bb60cbd3c386cbc6a`。无 Java 改动：默认 Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。

## 200. SDK 直接 page 方法空 cursor 头校验（已验证，v0.244）

v0.242 只让迭代 helper 拒绝空 nextCursor；直接使用 listSessions/listRuns/page 或 audit export/deliver 的 host 仍可能收到 `nextCursor: ''`。新增 `nextCursorFromHeaders(headers,name,stalledMessage)`：头缺失 `null` 返回 `null`，空字符串立即抛对应既有 `Session/Run/Approval/Approval vote/Audit pagination cursor did not advance`，非空返回原字符串。应用于 `listSessions`、`listRuns`、`listOwnedRuns`、`listApprovalsPage`、`listApprovalVotesPage`、`listAuditToolCalls`、`listPendingApprovals`，以及 `exportAuditToolCalls`、`deliverAuditToolCalls` 的 nextCursor 字段；迭代器继续由 page 与 `iterateCursorPages` 同规则保护。
Node guard 测试（总 25 不变）在空 sessions 头的 mock 下追加直接 `listSessions({limit:1})` 断言：抛 `Session pagination cursor did not advance`，期间只 1 次请求。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0244-*.log`。0.235 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0244-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_787cb27d05cd446daaf12da337f0cfb9`、`chatRun=run_65c5c1a192154928bfd0558a8c2acd59`、`iframeRun=run_1578fd58ece74896b3a17b96f59c80e5`。无 Java 改动：默认 Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。

## 201. v0.244 当前树 package 与双浏览器复验（已验证，v0.245）

当前 v0.244 树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.244.0-SNAPSHOT.jar`（58,621,362 bytes）；日志 `target/maven-package-v0245.log`。
以该 0.244 JAR 运行当前 v0.244 SDK/验收页真实无头浏览器：
- Edge `target/browser-acceptance-v0245-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_701f0f65a0c4414a8b26089fea5344f4`、`chatRun=run_14c3cb8659274eb8b1f065beed605086`、`iframeRun=run_1b50d326a60a42ae821b3877396db109`，exit 0。
- Chrome `target/browser-acceptance-v0245-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_2639304dc98f481699de77e3e3a17fe1`、`chatRun=run_7579efa1f78e4575aaf27eae8190092b`、`iframeRun=run_ea5df35b796f40f48bf9cc88211353a5`，exit 0。
本轮不改代码/测试；Node 沿用 v0.244 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。

## 202. SDK SSE 仅消费 message 事件（已验证，v0.246）

文档要求 `streamRun` 只解析默认 `message` SSE 事件，但旧解析器只收集 `data` 行，不记录 `event` 字段；命名事件（如 `event: heartbeat` 带非 JSON data）仍被 `JSON.parse` 并 yield 或抛 invalid JSON。现解析器保存当前 `event` 类型，空行分发时若类型既非缺省也非 `message` 则丢弃该事件 data（不 JSON.parse、不 yield、非 JSON 也不报错）；分发后（含无 data 的空事件）事件类型重置为空。保留 data 多行拼接、注释/CRLF、UTF-8 流式解码、错误协商与 abort 行为。
既有 streamRun Node 用例（总 25 不变）在 keep-alive 后插入 `event: heartbeat\ndata: not-json\n\n`，仍只收到 3 个默认事件。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0246-*.log`。0.244 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0246-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_adcc8f21e6024c0f8234fdde0291b3d4`、`chatRun=run_92c29815474647c48dea7920f9922d86`、`iframeRun=run_ec4c927d06d24bbcba5f2be54313d459`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。

## 203. SDK SSE Content-Type 校验（已验证，v0.247）

`streamRun` 对非 2xx 做安全映射，但 2xx 未校验 Content-Type；200 `application/json` 会在 EOF 前没有 SSE 空行而静默 yield 0 事件，调用方可能误以为空流。现确认 `response.ok` 与 `response.body` 后，取 `Content-Type` 的媒体类型部分（`;` 前、trim、小写），必须等于 `text/event-stream`（允许参数和大小写差异）；否则调用 `response.body.cancel()` 释放未读 body（忽略 cancel 错误），抛 `AgentXEmbedError('AgentX stream did not return text/event-stream', {status: response.status})`，不回显 Content-Type/body。非 2xx 仍走原安全错误映射，正常 SSE/命名事件过滤/abort 不变。
既有 streamRun Node 测试追加 withServer（总 25 不变）：返回 200 JSON，消费 streamRun 断言抛固定 `AgentX stream did not return text/event-stream`。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0247-*.log`。0.244 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0247-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_b9d2aa88786c4829a283d12c48104ced`、`chatRun=run_5595e02e1a2d4dff9e52287e10ec759b`、`iframeRun=run_9f0f64a0e1024d5993a04d5093b75541`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。

## 204. Node 第二宿主 SDK 验收复验（已验证，v0.248）

v0.230–v0.247 修改 SDK AbortSignal/游标/SSE 事件过滤与 Content-Type 后再跑真实 Node 第二宿主完整路径。使用当前 v0.247 SDK 与 0.244.0 JAR 运行：
```powershell
.\scripts\verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.244.0-SNAPSHOT.jar
```
日志 `target/node-host-v0248.log`，输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`、exit 0：`run=run_2dbe879479564058b6e8ba32d5950f23`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`。脚本自启停临时 Echo 服务/临时 SQLite/token 并 finally 清理；本轮不改代码/测试。Node SDK 沿用 v0.247 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 沿用 v0.241 **329/329、0 skipped**。该验收是 Node 无头 API 验收，不代表真实外部 MCP/业务系统、浏览器 iframe 沙箱或可访问性。

## 205. Chrome SSE 校验回归（已验证，v0.249）

v0.246–v0.247 增加 SSE 命名事件过滤与 Content-Type 校验后仅 Edge 真实浏览器复验；本轮用当前 v0.248 SDK/验收页与 0.244.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器），无源码/测试/配置改动。日志 `target/browser-acceptance-v0249-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_804e335d35b34aff9a465a26d57d918e`、`chatRun=run_7a3b8f6376ff4d698ba0acbd9a5e33d9`、`iframeRun=run_067a5264bea0476ba5039db4a554955b`，exit 0。与 Edge v0.247 复验 `target/browser-acceptance-v0247-full.log` 共同覆盖双浏览器。无 Java/SDK/测试改动：Node 沿用 v0.247 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；Node 第二宿主沿用 v0.248 日志。

## 206. SDK baseUrl 凭据/查询/片段拒绝（已验证，v0.250）

`AgentXEmbedClient` 构造只检查绝对 http(s)；URL userinfo 或 `?query`/`#fragment` 会与后续 API 路径拼接冲突。现除协议检查后：若 URL `username` 非空或 authority 部分含 `@` → `TypeError('baseUrl must not include credentials')`；若 `search`/`hash` 存在 → `TypeError('baseUrl must not include a query or fragment')`。错误文案固定不回显 URL 值；不限制 http(s) 主机/端口/path 前缀，去掉尾部斜杠与 fetch 箭头包装不变；仅 SDK 构造校验，不改服务端鉴权/API/CORS。
Node 首个 SDK 测试新增 3 个 `assert.throws`：含 `user:pw@`、`?tenant=other`、`#fragment`（总数 25 不变）。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0250-*.log`。0.244 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0250-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_eaf462b0aa314ff7accc01ef7d28647c`、`chatRun=run_1c2d842d11854ad791c82d97c8736036`、`iframeRun=run_d35655ed1c264070aa83010886d27976`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。

## 207. iframe base-url 凭据/查询/片段拒绝（已验证，v0.251）

v0.250 让 `AgentXEmbedClient` 构造拒绝带 userinfo/query/fragment 的 baseUrl，但 `agentx-frame-config.mjs` 的 `parseFrameConfig` 仍只校验绝对 http(s)，会让 iframe 配置先接受随后组件才失败。现 `parseFrameConfig` 在 URL 解析与协议检查后：`username` 非空或 authority 部分含 `@` → `AgentXFrameConfigError('base-url must not include credentials')`；`search`/`hash` 存在 → `AgentXFrameConfigError('base-url must not include a query or fragment')`。固定文案不回显 base-url/token/解析值。保留 http(s) 主机/端口/path 前缀（如 `/base/` 规范化）；fragment token 读取/长度上限/不持久化、session-id/theme 校验不变，SDK 构造校验仍为最后一层。
Node iframe-config 测试（总数 25 不变）在 unsafe 值测试补 3 个坏 base-url：含 `user:pw@`、`?tenant=other`、`#fragment`，断言固定类型/文案且不包含 token。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0251-*.log`。0.244 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0251-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_70ee555a985e4f46b61fc92580d51c95`、`chatRun=run_0eb59a51ed5744ce91dc71b5de1637a7`、`iframeRun=run_670d993312c84901b76e3d1a3dc6a46b`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。

## 208. SDK/iframe token 空白与换行拒绝（已验证，v0.252）

SDK 构造此前只把空字符串/null/非字符串当缺失，纯空白 token 仍会发送；含 CR/LF 的 token 依赖 fetch 抛错且可能不安全。现 SDK 构造：`!token || typeof token !== 'string' || token.trim().length === 0` → `TypeError('token is required')`；`token.includes('\r') || token.includes('\n')` → `TypeError('token must not contain line breaks')`。iframe `parseFrameConfig` 在既有空/长度校验外新增含 CR/LF → `AgentXFrameConfigError('token must not contain line breaks')`。固定文案不回显 token；有效 token 的保存/发送与不缓存/不持久化/不打印不变；base-url/session-id/theme 校验不变。
Node SDK 首测新增空白 token 与 `abc\ndef` 两个 `assert.throws`；iframe-config unsafe 测试新增含换行 token 断言且错误消息不含 token；总数仍 25。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0252-*.log`。0.244 JAR Edge 浏览器复验 exit 0，`target/browser-acceptance-v0252-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_82703b6d45d4475483094a26a21a0736`、`chatRun=run_3dcb54c326ca4562929fbccd324cd47d`、`iframeRun=run_ba05d6a231cf4fb19d45f22e6eeb88c5`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。

## 209. 校验加固后 Node 第二宿主复验（已验证，v0.253）

v0.250–v0.252 为 SDK 构造添加 baseUrl userinfo/query/fragment、空白 token 与 CR/LF token 校验，为 iframe 配置添加对应 base-url 与换行 token 校验；本轮用当前 v0.252 SDK 与 0.244.0 JAR 再次运行 `verify-embed-sdk-acceptance.ps1`，确认合法 baseUrl/token 的完整 SDK 路径不受影响。日志 `target/node-host-v0253.log`，输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`、exit 0：`run=run_dd36dff927ea45869ce04eac5c927f1e`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`。脚本自启停临时 Echo 服务/临时 SQLite/token 并 finally 清理；本轮不改代码/测试。Node SDK 沿用 v0.252 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 沿用 v0.241 **329/329、0 skipped**；浏览器沿用 v0.252 Edge 日志。该验收是 Node 无头 API 验收，不代表真实外部 MCP/业务系统、浏览器 iframe 沙箱或可访问性。

## 210. 校验加固后 Chrome 回归（已验证，v0.254）

v0.250–v0.252 为 SDK/iframe 添加 baseUrl userinfo/query/fragment、空白 token、CR/LF token 校验；Edge 已复验，本轮用当前 v0.253 SDK/验收页与 0.244.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器），无源码/测试/配置改动。日志 `target/browser-acceptance-v0254-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_0132faed249b4c95af0bddb2fddf2e9b`、`chatRun=run_35183fa956624bbabe133e5b12f25931`、`iframeRun=run_8d2f25e067d048499354dedb2cc0d807`，exit 0。与 Edge v0.252 复验 `target/browser-acceptance-v0252-full.log` 共同覆盖双浏览器。无 Java/SDK/测试改动：Node 沿用 v0.252 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；Node 第二宿主沿用 v0.253 日志。

## 211. v0.254 当前树 package 与双浏览器复验（已验证，v0.255）

v0.245 之后持续做了 SSE 事件过滤/Content-Type、游标与 baseUrl/token 校验及浏览器/Node 复验；本轮再次在 v0.254 当前树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.254.0-SNAPSHOT.jar`（58,621,369 bytes）；日志 `target/maven-package-v0255.log`。
以该 0.254 JAR 运行当前 v0.254 SDK/验收页真实无头浏览器：
- Edge `target/browser-acceptance-v0255-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_987f1837845044d1bb0715df8950cf4e`、`chatRun=run_bf22c01182ee46bbad98c22aad285c22`、`iframeRun=run_0912557b44264bafae29774838fbcb65`，exit 0。
- Chrome `target/browser-acceptance-v0255-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_579f3db9066143059f6ac9e74519a49f`、`chatRun=run_843d38c1d9ff42c898dda2300e7cea7e`、`iframeRun=run_c88e4bd8cdf342f8bac8555f63a4579f`，exit 0。
本轮不改代码/测试；Node 沿用 v0.252 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。

## 212. 仅 URL 密码字段的 baseUrl 回归测试（已验证，v0.256）

SDK 与 iframe 配置的 credentials 检查使用 `username` 非空或 authority 部分含 `@`，目的是同时覆盖 username 为空、仅携带 URL 密码字段的地址（`https://:pw@host`）。此前测试只有 `user:pw@`；本轮仅扩展测试（Node 总数仍 25）：`agentx-embed.test.mjs` 首个 SDK 测试新增 `https://:pw@agentx.example` → `baseUrl must not include credentials` 的 `assert.throws`；`iframe-config.test.mjs` unsafe base-url 清单新增 `https://:pw@agentx.example.com` → `/must not include credentials/`，继续断言不回显 token。无运行时/服务端改动，行为沿用 v0.250/v0.251 的 authority `@` 检查。
Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0256-*.log`。无运行时改动，浏览器沿用 v0.255 当前树新 JAR 的 Edge `target/browser-acceptance-v0255-full.log` 与 Chrome `target/browser-acceptance-v0255-chrome-full.log`；Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。

## 213. waitForRun 超时中止挂起轮询（已验证，v0.257）

`waitForRun(runId,{timeoutMs})` 原来只在 `await getRun` 返回后检查 deadline；单次 fetch 挂起时超时不生效。现每轮先算剩余 deadline，到期直接抛既有 `AgentXEmbedError('AgentX run wait timed out',{code:'wait_timeout'})` 并不再发下一次请求。未提供 caller signal：每次 `getRun` 使用内部 `AbortController.signal`，按剩余 deadline 设定 timer，到点 abort 该次轮询并映射固定 wait_timeout，finally 清 timer；终态仍优先返回。提供 caller signal：为保持 Chat 所有请求共用同一 signal 的既有契约与 v0.230 信号透传，`getRun` 仍收到同一个原 signal，用 `Promise.race` 与剩余 deadline timer 竞争，超时抛 wait_timeout 但不 abort caller signal；调用方可继续 abort 自己的 signal，挂起底层 fetch 超时后可能继续至 caller abort/settle（仅本地等待超时，不撤服务端已接受动作）；finally 清 timer，不自动重试。

Node 测试（总 25 不变）在 `waitForRun` 用例新增：无 signal 的挂起 fetch 20ms 后 `wait_timeout` 且 fetch signal.aborted=true；带 caller signal 的挂起 fetch 同样 `wait_timeout`，getRun 收到的 signal 与 caller signal 同一对象且未因超时 aborted；既有 signal 透传断言保留。Node **25/25**、tsc strict NodeNext exit 0，日志 `target/node-v0257-*.log`。0.254 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0257-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_5b0def1838334956829d1b3f1e2c6a66`、`chatRun=run_95a408f444eb45aaa40042fe779b5d76`、`iframeRun=run_833956d16a554d4aa09b816bd8b09a13`。无 Java 改动：默认 Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。

## 214. waitForRun 超时修复后 Node 第二宿主复验（已验证，v0.258）

v0.257 修改了 `waitForRun` 的 deadline 与挂起 fetch 处理：无 caller signal 时超时会 abort 内部轮询，有 caller signal 时保留原 signal 并 race timeout。本轮用当前 v0.257 SDK 与 0.254.0 JAR 再次运行 `verify-embed-sdk-acceptance.ps1`，确认完整 `createSession→startRun→streamRun→waitForRun→listEvents` 路径仍通过。日志 `target/node-host-v0258.log`，输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`、exit 0：`run=run_86b8a776248a4c1bb04383cfe5fe0c3b`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`。脚本自启停临时 Echo 服务/临时 SQLite/token 并 finally 清理；本轮不改代码/测试。Node SDK 沿用 v0.257 **25/25**/tsc 0；Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 沿用 v0.241 **329/329、0 skipped**；浏览器沿用 v0.257 Edge 日志。该验收是 Node 无头 API 验收，不代表真实外部 MCP/业务系统、浏览器 iframe 沙箱或可访问性。

## 215. waitForRun 超时修复后 Chrome 回归（已验证，v0.259）

v0.257 修改了 `waitForRun` 的剩余 deadline 与挂起 fetch 处理，并已通过 Node 单测/第二宿主与 Edge 复验；本轮用当前 v0.258 SDK/验收页与 0.254.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器），无源码/测试/配置改动。日志 `target/browser-acceptance-v0259-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_593f5ab6a77f492aa9f64ddae97a3d77`、`chatRun=run_c67eb4873a7343368fa326b984b7e41b`、`iframeRun=run_38a24ae8713f4f729861b50cef99e0b1`，exit 0。与 Edge v0.257 复验 `target/browser-acceptance-v0257-full.log` 共同覆盖双浏览器。无 Java/SDK/测试改动：Node 沿用 v0.257 **25/25**/tsc 0；Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；Node 第二宿主沿用 v0.258 日志。

## 216. v0.259 当前树 package 与双浏览器复验（已验证，v0.260）

v0.257 为 `waitForRun` 增加按剩余 deadline 约束单次 getRun 的超时处理，并完成 Node/Edge/Chrome 回归。本轮在 v0.259 当前树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.259.0-SNAPSHOT.jar`（58,621,377 bytes）；日志 `target/maven-package-v0260.log`。

以该 0.259 JAR 运行当前 v0.259 SDK/验收页真实无头浏览器：Edge `target/browser-acceptance-v0260-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_a0a2d4a53b2c4de68b614ecfcadd93c4`、`chatRun=run_90a1f742596c45a5bc114db028337473`、`iframeRun=run_42ae7bef535a4259ba947c6ba4a44751`，exit 0；Chrome `target/browser-acceptance-v0260-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_acdc0ec5cf7048699bcf6ed162d69687`、`chatRun=run_50b05e4db37b4d4fa5b6bb0d075f32ce`、`iframeRun=run_a164668f0c544783bcd2f64ce263e565`，exit 0。本轮不改代码/测试；Node 沿用 v0.257 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。

## 217. 官方 MCP SDK 本地协议验收复验（已验证，v0.261）

v0.260 当前树主要完成嵌入式 SDK/浏览器与测试加固；默认 Maven 测试不含类名不匹配 `*Test` 的 `OfficialMcpSdkAcceptance`。本轮显式运行 `verify-mcp-sdk-acceptance.ps1 -MavenSettings target\local-build-settings.xml -MavenRepoLocal target\build-m2` 复验当前树通过官方 MCP SDK 独立回环对端的握手、分页 tools/list、只读/写分类与 tools/call，防回归。日志 `target/mcp-sdk-v0261.log`：Maven reactor 到 `agentx-connector-mcp` BUILD SUCCESS，`Running com.agentx.platform.connector.mcp.OfficialMcpSdkAcceptance`，`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，最终输出 `OFFICIAL MCP SDK ACCEPTANCE PASSED`，exit 0。脚本自行启动/关闭 Node 回环服务器；该类不计入默认 Maven 329，不是外部 MCP 生产服务器/真实模型验收，也不新增对外部 MCP 的阻塞解除。

本轮不改代码/测试。Node SDK 沿用 v0.257 **25/25**/tsc 0；默认 Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；浏览器沿用 v0.260 当前树新 JAR 双浏览器日志。
## 218. SDK 类型声明 JSDoc 时机/边界同步（已验证，v0.262）

v0.250–v0.257 已更新嵌入 SDK 的 baseUrl/token 构造校验和 `waitForRun` 超时行为，但 `.d.mts` 只有函数签名，没有这些边界提示。本轮仅补充类型声明 JSDoc，不改运行时：`AgentXEmbedClientOptions.baseUrl` 为绝对 http(s) URL，必须省略 URL userinfo、query 和 fragment，允许 path 前缀；`token` 为短时 embed bearer token，必须非空白且不含 CR/LF；`waitForRun` 的 `timeoutMs` 也约束挂起的单次 getRun，无 caller signal 时在 deadline 中止挂起轮询，有 caller signal 时每次 getRun 收到同一个原 signal，超时以 `wait_timeout` reject 但不 abort 该 caller signal。

仅 `.d.mts` 注释与版本/文档改动，无 `.mjs` 行为变化。Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0262-*.log`。浏览器沿用 v0.260 当前树新 JAR 双浏览器日志（`target/browser-acceptance-v0260*.log`）；Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。

## 219. 当前树 PostgreSQL 16 实库复验（已验证，v0.263）

v0.241 后当前树有大量嵌入 SDK/文档与 POM 版本推进，本轮在 v0.262 当前树运行 `verify-postgres.ps1 -HostPort 55527 -MavenRepoLocal target\build-m2`：退出 0，默认与 PostgreSQL profile 合计 **329 run / 0 failures / 0 errors / 0 skipped**；`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55527/agentx_test`，Maven reactor BUILD SUCCESS（0.262.0-SNAPSHOT）。脚本 finally 删除一次性 `agentx-pg-verify` 容器；复查 `docker ps` 无该容器残留。日志 `target/postgres-acceptance-v0263.log`。

本轮不改代码/测试；Node SDK 沿用 v0.262 **25/25**/tsc 0；默认 SQLite Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**（4 个 PG profile 跳过在实库运行时全部执行）；浏览器沿用 v0.260 当前树新 JAR 双浏览器日志。该复验是 PostgreSQL 16 一次性容器，不是生产数据库/长时高并发/回滚/零停机验收。
## 220. 当前树 PostgreSQL 备份/恢复演练（已验证，v0.264）

v0.263 已在当前树完成 PostgreSQL 16 实库全量验收；本轮再运行真实 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore` 的一次性容器恢复演练，确认 13 张 AgentX 表的数据与 schema 版本可恢复。命令 `verify-postgres-backup-restore.ps1 -HostPort 55528 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`，exit 0，日志 `target/postgres-backup-restore-v0264.log`：全量实库测试 **329 run / 0 failures / 0 errors / 0 skipped**，`PostgreSQL acceptance passed`、`pg_dump completed.`、`pg_restore completed.`，`schema version after restore=12`，13 个 AgentX 表行数一致（schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、其余审批/配额/成本/OAuth/SIEM/vote=0、migration_history=12），输出 `POSTGRES BACKUP/RESTORE DRILL PASSED`；一次性 `agentx-pg-backup`（及 `agentx-pg-verify`）容器已清理，`docker ps` 无残留。

这是恢复演练，不是 down migration、PITR、生产定时备份、回滚验证或零停机验收；不修改旧迁移/生产代码/测试计数。本轮不改代码/测试；Node SDK 沿用 v0.262 **25/25**/tsc 0；默认 SQLite Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；浏览器沿用 v0.260 当前树新 JAR 双浏览器日志。
## 221. Chat 发送结束清理 AbortController（已验证，v0.265）

Chat `sendMessage` 的 finally 只清 `_abort=null`，不 abort controller。v0.257 起带 caller signal 的 `waitForRun` 超时以 `wait_timeout` reject 但不 abort caller signal（保持 caller 控制），因此 Chat 的 10s wait 超时后其内部那一次挂起 `getRun` fetch 可能继续在途；成功结束后 controller 也未被释放。现 finally 仅当 `this._abort === controller` 时清空并 `controller.abort()`；不影响 Stop/newSession/断开连接等既有 abort 路径，所有请求仍共用同一个 controller.signal；终态处理后取消尾部请求。Chat 现有首个测试新增断言：发送完成、`isSending=false` 后 `messageRequests[0].signal.aborted === true`；Node 测试总数仍 25。

环境注意：本轮 pwsh 默认 `node` 指向 Node 14（无 `node:test`），Node 测试/tsc/浏览器脚本显式使用 `C:\Users\Administrator\AppData\Local\ms-playwright-go\1.50.1\node.exe`（v22.13.1）并置于 PATH。Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0265-*.log`。0.259 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0265-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_4995fdaf46ef40d68edea5c97f4c7054`、`chatRun=run_d2b29b8b79574867afadae765b9b7d7a`、`iframeRun=run_a192a45db408429993d1bd8e3604f276`。无 Java 改动：默认 Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 实库 **329/329、0 skipped**。
## 222. Chat controller 清理后 Chrome 回归（已验证，v0.266）

v0.265 修改 `<agentx-chat>` `sendMessage` finally，在仍持有当前 controller 时清空并 abort，已通过 Node 与 Edge 复验；本轮用当前 v0.265 SDK/验收页与 0.259.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（显式将 Playwright 自带 Node v22.13.1 置于 PATH，避免默认 Node 14 无 node:test），无源码/测试/配置改动。日志 `target/browser-acceptance-v0266-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_475a83b2c74e4be890528345d6bdff41`、`chatRun=run_46038e671c3a4de191ca31c1412ee64e`、`iframeRun=run_eb0fa66ba83e4c5997bc66591183059a`，exit 0。与 Edge v0.265 复验 `target/browser-acceptance-v0265-full.log` 共同覆盖双浏览器。无 Java/SDK/测试改动：Node 沿用 v0.265 **25/25**/tsc 0；Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
## 223. v0.266 当前树 package 与双浏览器复验（已验证，v0.267）

v0.265 为 `<agentx-chat>` sendMessage finally 增加 controller 清理/abort（并已有 Node/Edge/Chrome 复验）。本轮在 v0.266 当前树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.266.0-SNAPSHOT.jar`（58,621,376 bytes）；日志 `target/maven-package-v0267.log`。

以该 0.266 JAR 运行当前 v0.266 SDK/验收页真实无头浏览器（Playwright Node v22.13.1 置于 PATH）：Edge `target/browser-acceptance-v0267-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_255eda42268c43679776a0e843e67a68`、`chatRun=run_e8884b3333b94794abe9db480cc1cd14`、`iframeRun=run_b0961cb8171643e283f7b9c486eb339a`，exit 0；Chrome `target/browser-acceptance-v0267-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_920fc09aca1d4a26a959a3287bb56625`、`chatRun=run_fe50148ea32d4631ace71d270b380dbf`、`iframeRun=run_25e0ab5c74aa45cdb20d83aa8de6626f`，exit 0。本轮不改代码/测试；Node 沿用 v0.265 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 224. SDK 禁用响应缓存与重定向（已验证，v0.268）

AgentX SDK 浏览器 GET 响应包含会话/运行等敏感数据；服务端多数 JSON API 未显式设置 Cache-Control（仅审计导出等设了 no-store），Fetch 默认 HTTP 缓存策略可能依赖响应头/启发式缓存；默认 `redirect: follow` 也会让带 Bearer 的请求自动跟随 3xx。为使 SDK fail-safe，`requestWithMeta` 与 `streamRun` 的 fetch init 显式设置 `cache: "no-store"`（不读写浏览器 HTTP 缓存）与 `redirect: "error"`（重定向由 fetch 拒绝，不跟随；网络/重定向错误仍作为 fetch 抛出的错误传播）。Node 首个 SDK 测试增加自定义 fetch 捕获 init，调用 `listSessions()` 并断言 `cache==="no-store"`、`redirect==="error"`；无服务端/API/DB 改动。

Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0268-*.log`（Node v22.13.1）。0.266 JAR Edge 真实验收 exit 0，`target/browser-acceptance-v0268-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_29a79f7bf167420d921bcacf48f1798d`、`chatRun=run_0c749b2f1a26438c88b32223f3c71339`、`iframeRun=run_0b346161b91e438b87af54667255a1eb`；Node 第二宿主验收 exit 0，`target/node-host-v0268.log`：`run=run_45a0ee57931141188a14feb40a517c8c`、`terminal=run.completed`、`lastSequence=7`、`listLimits=true`。无 Java 改动：默认 Maven 沿用 v0.267 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
## 225. SDK fetch 加固后 Chrome 回归（已验证，v0.269）

v0.268 为 SDK 普通 fetch 与 SSE fetch 显式设置 `cache:'no-store'`、`redirect:'error'`，已通过 Node 单测/Node 第二宿主与 Edge 复验；本轮用当前 v0.268 SDK/验收页与 0.266.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（Playwright 自带 Node v22.13.1 置于 PATH），无源码/测试/配置改动。日志 `target/browser-acceptance-v0269-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_e9a42124b23b49e69fccdcf082a07beb`、`chatRun=run_faa83aa4f70141698cd19a663271f605`、`iframeRun=run_b6a87fd727f74999b703bd236ca99003`，exit 0。与 Edge v0.268 复验 `target/browser-acceptance-v0268-full.log` 共同覆盖双浏览器。无 Java/SDK/测试改动：Node 沿用 v0.268 **25/25**/tsc 0；Maven 沿用 v0.267 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
## 226. 服务端 API 响应统一 no-store（已验证，v0.270）

v0.268 在 SDK 侧设置 fetch `cache:'no-store'`；但服务端 `/v1/**` 的多数 JSON 响应此前未显式设置 Cache-Control，非 SDK 客户端或缓存层仍可能按默认规则处理敏感会话/运行/审批读取。现于 `WebCorsConfiguration` 新增独立 `WebMvcConfigurer`，注册只作用于 `/v1/**` 的 `HandlerInterceptor`，在 `preHandle` 设置 `Cache-Control: no-store`；流式 SSE 在响应提交前同样设置该头。保持既有 CORS 白名单/暴露头/鉴权/业务语义不变，不影响非 `/v1` 路径；导出等已设置 no-store 的控制器结果保持一致。`CorsApiTest.exposesOnlyTheCursorResponseHeadersToAllowedOrigins` 的 `/v1/audit/tool-calls` 真实 HTTP 响应新增断言 `Cache-Control` 含 `no-store`。

`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.269.0-SNAPSHOT.jar`（58,623,476 bytes）；日志 `target/maven-package-v0270.log`。本轮不改嵌入 SDK；Node 沿用 v0.268 **25/25**/tsc 0、Node 第二宿主与 Edge/Chrome 日志；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
## 227. API no-store 策略后双浏览器回归（已验证，v0.271）

v0.270 为 `/v1/**` 增加 `Cache-Control: no-store` interceptor 并通过 Maven H2 测试；本轮以包含该改动的 0.269.0 JAR（`target/maven-package-v0270.log` 产物）和当前 v0.270 SDK/验收页确认真实浏览器完整 smoke 通过，检查流式 SSE 与普通请求路径未受响应头策略影响（Playwright Node v22.13.1 置于 PATH）。Edge `target/browser-acceptance-v0271-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_c00fb9ff603a4c1eab474eccf866bd00`、`chatRun=run_c8a1dd2ebba24d638e019ace380ded9f`、`iframeRun=run_d91d2f966f8c49bd901d0111d833e78a`，exit 0；Chrome `target/browser-acceptance-v0271-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_5ba640d8496a46c9a60b280c596862f7`、`chatRun=run_4110a93aa7f84794a468cd8262f6bced`、`iframeRun=run_21f9db7445434d3d99f311cda72af80a`，exit 0。本轮不改代码/测试；Node 沿用 v0.268 **25/25**/tsc 0；Maven 沿用 v0.270 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
## 228. SSE fetch 加固测试覆盖（已验证，v0.272）

v0.268 为普通请求与 `streamRun` SSE fetch 都设置了 `cache:'no-store'`、`redirect:'error'`；既有 Node 测试仅断言普通 `listSessions` 请求的 init。现于 SSE 关键测试中包装 `fetch` 捕获 `streamRun` 的 init 并委托 globalThis.fetch，在流读取后断言 `streamInit.cache==='no-store'`、`streamInit.redirect==='error'`。不改运行时/服务端/API/DB。

Node **25/25**（SDK 12 + chat 7 + iframe config 4 + iframe host 2）、tsc strict NodeNext exit 0；日志 `target/node-v0272-*.log`（Node v22.13.1）。运行时沿用 v0.268；服务端沿用 v0.270 当前树 Maven **329/325/4 skipped**、PG 16 沿用 v0.263/264 **329/329、0 skipped**；Edge/Chrome 沿用 v0.271 当前树 no-store 双浏览器日志。
## 229. API no-store 后 PostgreSQL 16 实库复验（已验证，v0.273）

v0.270 为 `/v1/**` 新增 `WebMvcConfigurer`/interceptor（no-store 响应头），v0.271 已有当前 JAR 双浏览器验收；本轮在 v0.272 当前树运行 `verify-postgres.ps1 -HostPort 55529 -MavenRepoLocal target\build-m2` 重跑 PostgreSQL 16 实库全量迁移/JDBC/运行验收，确认 Spring 配置/应用上下文在 PG profile 下正常装配，所有 329 测试零跳过通过。exit 0：**329 run / 0 failures / 0 errors / 0 skipped**，Maven reactor BUILD SUCCESS（0.272.0-SNAPSHOT），`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55529/agentx_test`；脚本 finally 删除一次性 `agentx-pg-verify` 容器，复查 `docker ps` 无该容器。日志 `target/postgres-acceptance-v0273.log`。

本轮不改代码/测试；Node 沿用 v0.272 **25/25**/tsc 0；默认 SQLite Maven 沿用 v0.270 当前树 **329/325/4 skipped**（4 个 PG profile 跳过在实库运行时全部执行）；浏览器沿用 v0.271 当前树 no-store 双浏览器日志。该复验是 PostgreSQL 16 一次性容器，不是生产数据库/长时高并发/回滚/零停机验收。
## 230. SDK 重定向拒绝行为测试（已验证，v0.274）

既有测试断言 `redirect:'error'` init 存在；本轮新增行为测试证明该选项实际生效：使用 `withServer` 让 `/v1/sessions` 返回 `302 Location: /redirected-target`，`AgentXEmbedClient.listSessions()` 必须 reject；若跟随则目标会以 200 `[]` 返回并使调用 resolve。测试记录 `redirectedTargetHit` 并断言为 false，证明未跟随重定向。仅测试改动，不改运行时/服务端。

Node **25/25**（SDK 12 + chat 7 + iframe config 4 + iframe host 2）、tsc strict NodeNext exit 0；日志 `target/node-v0274-*.log`（Node v22.13.1）。运行时沿用 v0.268；服务端沿用 v0.270 当前树 Maven **329/325/4 skipped**；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**；浏览器沿用 v0.271 当前树 no-store 双浏览器日志。
## 231. v0.274 当前树 package 复验（已验证，v0.275）

在 v0.270–v0.274 的 API no-store interceptor、测试补充与 POM 版本推进后，本轮对当前 v0.274 树执行默认 Maven package，确认重新生成带 no-store 策略的 0.274 JAR 并通过默认测试。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.274.0-SNAPSHOT.jar`（58,623,468 bytes）；日志 `target/maven-package-v0275.log`。本轮不改代码/测试；Node 沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**；浏览器沿用 v0.271 no-store 双浏览器日志（0.269 JAR 与当前 SDK）；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 232. no-store 当前 JAR Node 第二宿主复验（已验证，v0.276）

v0.275 已用当前 v0.274 树重新 package 生成包含 API no-store interceptor 的 0.274.0 JAR。本轮用该 JAR 与当前 v0.274 SDK/Node 第二宿主验收脚本（Node v22.13.1 置于 PATH）验证 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路；SSE 与普通请求同时受服务端 no-store 与新 SDK fetch 选项影响。`verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.274.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0276.log`：`run=run_935140e0282b47e69c0785b54cd5703f`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；Maven 沿用 v0.275 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**；浏览器沿用 v0.271 no-store 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
## 233. 当前 0.274 JAR 双浏览器复验（已验证，v0.277）

v0.275 重新 package 生成了包含 API no-store interceptor 的 0.274.0 JAR，v0.276 已通过 Node 第二宿主；v0.271 的双浏览器日志使用较早的 0.269 JAR。本轮以当前 0.274 JAR + 当前 v0.274 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一当前 JAR（Playwright Node v22.13.1 置于 PATH）。

Edge `target/browser-acceptance-v0277-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_cfe476cd8c194f5b8d4fd93e85ddc4e2`、`chatRun=run_ba4da7517b434228af313d50d287ec99`、`iframeRun=run_6e4761257c80472e9ee3450cf460b65b`，exit 0；Chrome `target/browser-acceptance-v0277-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_2812dc50fb204348aa88327887724a9a`、`chatRun=run_4eca1ce346f048b1b7980a2834dd090b`、`iframeRun=run_4176d411edda4a47af25bba332069712`，exit 0。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；Maven 沿用 v0.275 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
## 234. API no-store 后 PostgreSQL 备份/恢复演练复验（已验证，v0.278）

v0.270 新增 API no-store interceptor 后，v0.273 已重跑 PostgreSQL 16 实库全量验收；本轮再运行真实 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore` 的一次性容器恢复演练，确认 13 张 AgentX 表数据与 schema 版本在当前树可恢复。命令 `verify-postgres-backup-restore.ps1 -HostPort 55530 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`，exit 0，日志 `target/postgres-backup-restore-v0278.log`：全量实库测试 **329 run / 0 failures / 0 errors / 0 skipped**，`PostgreSQL acceptance passed`、`pg_dump completed.`、`pg_restore completed.`，`schema version after restore=12`，13 个 AgentX 表行数一致（schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、其余审批/配额/成本/OAuth/SIEM/vote=0、migration_history=12），输出 `POSTGRES BACKUP/RESTORE DRILL PASSED`；一次性 `agentx-pg-backup`（及 `agentx-pg-verify`）容器已清理，`docker ps` 无残留。

这是恢复演练，不是 down migration、PITR、生产定时备份、回滚验证或零停机验收；不修改旧迁移/生产代码/测试计数。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 SQLite Maven 沿用 v0.275 当前树 **329/325/4 skipped**；浏览器沿用 v0.277 当前 0.274 JAR 双浏览器日志。
## 235. 官方 MCP SDK 本地协议验收再次复验（已验证，v0.279）

v0.261 后经过 API no-store/浏览器/SDK 测试加固，默认 Maven 测试仍不包含类名不匹配 `*Test` 的 `OfficialMcpSdkAcceptance`。本轮在当前 v0.278 树显式运行该独立官方 MCP SDK 回环对端验收，确认握手、分页 tools/list、只读/写分类、tools/call 无回归。命令 `verify-mcp-sdk-acceptance.ps1 -MavenSettings target\local-build-settings.xml -MavenRepoLocal target\build-m2`（Playwright 自带 Node v22.13.1 置于 PATH）。日志 `target/mcp-sdk-v0279.log`：Maven reactor 到 `agentx-connector-mcp` BUILD SUCCESS，`Running com.agentx.platform.connector.mcp.OfficialMcpSdkAcceptance`，`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，最终 `OFFICIAL MCP SDK ACCEPTANCE PASSED`，exit 0。脚本自行启动/关闭 Node 回环服务器；该类不计入默认 Maven 329，不是外部 MCP 生产服务器/真实模型验收，也不解除外部 MCP 阻塞。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.275 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.277 当前 0.274 JAR 双浏览器日志。
## 236. v0.279 当前树 package 复验（已验证，v0.280）

在 v0.270–v0.279 的 API no-store、SDK 测试加固、PostgreSQL 备份恢复演练与官方 MCP SDK 复验后，本轮对当前 v0.279 树执行默认 Maven package，确认重新生成含 no-store 策略的 0.279 JAR 并通过默认测试。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.279.0-SNAPSHOT.jar`（58,623,474 bytes）；日志 `target/maven-package-v0280.log`。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.277 当前 0.274 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 237. 0.279 JAR Node 第二宿主复验（已验证，v0.281）

v0.280 用当前 v0.279 树重新 package 生成包含 API no-store interceptor 的 0.279.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。`verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.279.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0281.log`：`run=run_d931309c50434bb182aef0eb42981c59`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.280 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.277 当前 0.274 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
## 238. 0.279 JAR 双浏览器复验（已验证，v0.282）

v0.280 重新 package 生成 0.279.0 JAR，v0.281 已通过 Node 第二宿主；本轮用该 JAR 与当前 v0.279 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.279 JAR（Playwright Node v22.13.1 置于 PATH）。Edge `target/browser-acceptance-v0282-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_a0fd6eec3a284591ab097e58630feeb7`、`chatRun=run_a021aa2f533444d5b20879785a4eeb01`、`iframeRun=run_be3d7c5de55840389388575d4e0b148b`，exit 0；Chrome `target/browser-acceptance-v0282-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_ea70318769004704aac23f7dd59d72eb`、`chatRun=run_3db7e146bb954f2197d1e135085d4d96`、`iframeRun=run_3408fb902f1247abad78c923e560ada0`，exit 0。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.280 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
## 239. v0.282 当前树 package 复验（已验证，v0.283）

当前 v0.282 树在 v0.280 后仅推进文档/POM 版本，本轮再次执行默认 Maven package，确认生成 0.282 JAR 并默认测试通过。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.282.0-SNAPSHOT.jar`（58,623,469 bytes）；日志 `target/maven-package-v0283.log`。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.282 当前 0.279 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 240. 0.282 JAR Node 第二宿主复验（已验证，v0.284）

v0.283 用当前 v0.282 树重新 package 生成包含 API no-store interceptor 的 0.282.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。`verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.282.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0284.log`：`run=run_322567eee48b4cecb6b8c5fa548ce275`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.283 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.282 当前 0.279 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
## 241. 0.282 JAR 双浏览器复验（已验证，v0.285）

v0.283 重新 package 生成 0.282.0 JAR，v0.284 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.282 JAR（Playwright Node v22.13.1 置于 PATH）。Edge `target/browser-acceptance-v0285-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_78e59a87084e45abbaa7dc1b40dfff52`、`chatRun=run_a0fd8d2d771d4d848ab7453a7fe11206`、`iframeRun=run_6465c50b7ef841249525f582024c8399`，exit 0；Chrome `target/browser-acceptance-v0285-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_26942baca9f94c85a683c8fd69c5808c`、`chatRun=run_359c7b90de5b4e5bbb80ad166d1acb14`、`iframeRun=run_b902b3042f564bb7b39805a93c02c2aa`，exit 0。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.283 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
## 242. v0.285 当前树 package 复验（已验证，v0.286）

当前 v0.285 树在 v0.283 后仅推进文档/POM 版本，本轮再次执行默认 Maven package，确认生成 0.285 JAR 并默认测试通过。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.285.0-SNAPSHOT.jar`（58,623,477 bytes）；日志 `target/maven-package-v0286.log`。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.285 当前 0.282 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 243. 0.285 JAR Node 第二宿主复验（已验证，v0.287）

v0.286 用当前 v0.285 树重新 package 生成包含 API no-store interceptor 的 0.285.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。`verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.285.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0287.log`：`run=run_101a46582979416e8778d6f2abd9635c`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.286 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.285 当前 0.282 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
## 244. 0.285 JAR 双浏览器复验（已验证，v0.288）

v0.286 重新 package 生成 0.285.0 JAR，v0.287 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.285 JAR（Playwright Node v22.13.1 置于 PATH）。Edge `target/browser-acceptance-v0288-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_e22701a940e24b7d890bff874a8539eb`、`chatRun=run_ddc27498daf146bd82c8ef336420495c`、`iframeRun=run_6aa42f4d2781449b968e3ce966bb917c`，exit 0；Chrome `target/browser-acceptance-v0288-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_045bee6e5af643d3ad456a5080a52cb9`、`chatRun=run_451fc7d123c7446a8f965e9f2f83677a`、`iframeRun=run_1b56e0c5e3104966af4d47fc604d0f61`，exit 0。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.286 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
## 245. v0.288 当前树 package 复验（已验证，v0.289）

当前 v0.288 树在 v0.286 后仅推进文档/POM 版本，本轮再次执行默认 Maven package，确认生成 0.288 JAR 并默认测试通过。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.288.0-SNAPSHOT.jar`（58,623,469 bytes）；日志 `target/maven-package-v0289.log`。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.288 当前 0.285 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 246. 0.288 JAR Node 第二宿主复验（已验证，v0.290）

v0.289 用当前 v0.288 树重新 package 生成包含 API no-store interceptor 的 0.288.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。`verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.288.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0290.log`：`run=run_7bb87516c11e4b09b121bda1df75bca8`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.289 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.288 当前 0.285 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
## 247. 0.288 JAR 双浏览器复验（已验证，v0.291）

v0.289 重新 package 生成 0.288.0 JAR，v0.290 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.288 JAR（Playwright Node v22.13.1 置于 PATH）。Edge `target/browser-acceptance-v0291-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_ef44549cf9354cada4c772a0f16f9c9f`、`chatRun=run_d8ec1f5f9355412e9f0e329478cda645`、`iframeRun=run_119fcd43eaec4cbdb8c92dff7f1028f8`，exit 0；Chrome `target/browser-acceptance-v0291-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_5ed31e57ca444f828a2c26f76af874ff`、`chatRun=run_f2c7370832da4021b0147d0b2ae8d734`、`iframeRun=run_1abb21d942104363a572b84aeb0db582`，exit 0。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.289 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
## 248. v0.291 当前树 package 复验（已验证，v0.292）

当前 v0.291 树在 v0.289 后仅推进文档/POM 版本，本轮再次执行默认 Maven package，确认生成 0.291 JAR 并默认测试通过。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.291.0-SNAPSHOT.jar`（58,623,462 bytes）；日志 `target/maven-package-v0292.log`。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.291 当前 0.288 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 249. 0.291 JAR Node 第二宿主复验（已验证，v0.293）

v0.292 用当前 v0.291 树重新 package 生成包含 API no-store interceptor 的 0.291.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。`verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.291.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0293.log`：`run=run_36c64b891dbe4ec594f5cb5dff002aed`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.292 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.291 当前 0.288 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
## 250. 0.291 JAR 双浏览器复验（已验证，v0.294）

v0.292 重新 package 生成 0.291.0 JAR，v0.293 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.291 JAR（Playwright Node v22.13.1 置于 PATH）。Edge `target/browser-acceptance-v0294-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_b2c1d9e473bd4e6994e1ed9d566cf662`、`chatRun=run_a5a92eeaaf5843b58de7989a5311aa03`、`iframeRun=run_d1bdb61667af495d8025121051ab3df3`，exit 0；Chrome `target/browser-acceptance-v0294-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_6a9465ca438048e7918c18632885a705`、`chatRun=run_ec93ead802214aacbbcfa6b3765bce39`、`iframeRun=run_e2b79a53b7ed4384bdb74f40fba4ec09`，exit 0。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.292 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
## 251. v0.294 当前树 package 复验（已验证，v0.295）

当前 v0.294 树在 v0.292 后仅推进文档/POM 版本，本轮再次执行默认 Maven package，确认生成 0.294 JAR 并默认测试通过。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.294.0-SNAPSHOT.jar`（58,623,469 bytes）；日志 `target/maven-package-v0295.log`。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.294 当前 0.291 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 252. 0.294 JAR Node 第二宿主复验（已验证，v0.296）

v0.295 用当前 v0.294 树重新 package 生成包含 API no-store interceptor 的 0.294.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。`verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.294.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0296.log`：`run=run_f297304efde34fda862a9e6a89e20986`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.295 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.294 当前 0.291 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
## 253. 0.294 JAR 双浏览器复验（已验证，v0.297）

v0.295 重新 package 生成 0.294.0 JAR，v0.296 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.294 JAR（Playwright Node v22.13.1 置于 PATH）。Edge `target/browser-acceptance-v0297-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_ce263041fd69452896fe2d269daeae6d`、`chatRun=run_46365b3d77f04239884e8cb0d23878a2`、`iframeRun=run_900edcdf971e45c2995673b57cce97f0`，exit 0；Chrome `target/browser-acceptance-v0297-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_eb52d54880134665a4da2951b9a44a3b`、`chatRun=run_1245923adfbe486f833a9a7a396cc8df`、`iframeRun=run_a9b132efb70e47899e9abdcec0c4e54e`，exit 0。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.295 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
## 254. v0.297 当前树 package 复验（已验证，v0.298）

当前 v0.297 树在 v0.295 后仅推进文档/POM 版本，本轮再次执行默认 Maven package，确认生成 0.297 JAR 并默认测试通过。`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.297.0-SNAPSHOT.jar`（58,623,472 bytes）；日志 `target/maven-package-v0298.log`。本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.297 当前 0.294 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
## 解除阻塞后需要补的记录

- 使用的服务版本/提交、环境（区域、模型、MCP/业务系统版本）、日期、执行人。
- 每节的 runId、终态、事件类型摘要、审批/幂等结果、通过的脚本命令与退出码。
- 失败时的安全错误文案与定位信息，不包含密钥、token、请求参数、工具结果或业务敏感数据。
- 验收通过前不要更新 README 的“已在线验收”表述，也不要把本文件的阻塞项改写成通过。

## v0.301 · 知识库 RAG 验收补充（离线 contract 与真实模型严格区分）

1. 离线 contract 验收：显式开启 `agentx.knowledge.enabled=true`，嵌入使用 `contract` provider；运行时可使用 `agentx.runtime=contract` 或 `agentscope`。上传本地合成 Markdown/CSV 文档，等待 Worker 状态收敛至 `READY`。
2. 检索测试台为只读接口，不创建 Run；必须展示文档名、headingPath、locator、BM25/向量/RRF/Rerank 分数以及受 `maxContextChars` 裁剪的父块上下文。
3. Agent 绑定只能来自服务端版本快照；旧 Run 必须保持 pinned 版本绑定。未绑定版本不得出现 `knowledge_search`。
4. 调试页与 `<agentx-chat>` 的来源引用仅作纯文本渲染，不形成 HTML 元素；`retrieval.completed` 只允许定位元数据与不超过 300 字符的摘录。
5. 在线真实模型验收：`agentx.knowledge.embedding.provider` 使用 `openai-compatible` 或 `dashscope`，通过环境变量提供密钥并显式配置 `base-url`；缺密钥、空地址、未知 provider 或嵌入维度不一致必须启动即失败。Rerank 同理显式启用。
6. 真实模型验收必须重新上传文档并重建真实索引，禁止混用 contract 索引（索引表记录 `embedding_model` 与维度）。不得把 API Key、base URL、上游错误正文写入浏览器、Agent 版本表、知识库表、日志或审计。
7. 本轮已通过真实浏览器知识库 E2E（`console-e2e.mjs` 的 `knowledge-upload-govern-search-agent-citations`）与 `verify-all.ps1 -Profile Full`（PostgreSQL 16、浏览器矩阵、console E2E）。本节仅证明离线 contract 验收；在线真实模型验收仍需按上述步骤单独执行并记录。
