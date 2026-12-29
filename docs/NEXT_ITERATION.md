# 下一轮开发任务清单｜阶段六：生产交付与企业级加固（v0.302）

2026-12-29 · 状态：**已交付（v0.302，Full 验收通过）** · 基线：`v0.301.0-SNAPSHOT`（`fe80f9e`，schema V20） · [返回路线图](ROADMAP.md) · [上轮归档（v0.301）](iterations/v0.301-knowledge-rag.md)

> 本文档为正式可指派的下一轮任务清单，**不包含已实现代码**。按已确认的**选项 A（范围紧凑）**：继续暂挂阶段二（`wl95` 真实业务试点，待外部环境就绪），暂缓 `pgvector` 与远程 OCR 解析器；主线聚焦**阶段六 · 生产交付与企业级加固（M0～M4，`AX-029`～`AX-036`）**。全部任务均可在本地离线或 Docker 环境中可重复验收。执行人请按依赖、模块边界与验收标准逐项交付，每完成一项勾选并附测试/报告引用。

## 1. 目标与关键交付

1. **容器化与多实例安全基线（M0）**：交付生产级多阶段 `Dockerfile`、双实例 `docker-compose.prod.yml`（PG 16 + 反代模板）与零真实密钥的 `.env.prod.example`；将控制台登录失败限流落库以支持多实例共享防爆破；修复备份/恢复演练脚本使其动态覆盖全部 `agentx_*` 表（V1–V21）。
2. **OIDC/SSO 与运维可观测性闭环（M1）**：基于既有 `ConsoleAuthProvider` 落地标准 OIDC（Auth Code + PKCE + JWKS）；补齐 SIEM/告警投递状态持久化与控制台只读“运维概览”页；补齐知识库详情页元数据在线编辑 UI（对接 `expectedRevision` 409 冲突）。
3. **性能基准与可选低延迟唤醒（M2）**：提供离线可重复双实例 + PG 16 + 10k 分块知识库压测报告脚本；基于实测结果落地可选 PostgreSQL `LISTEN/NOTIFY` SSE 唤醒（轮询兜底、默认关闭）。
4. **严格 CSP 与跨浏览器引擎验收（M3）**：在无 `unsafe-inline`/`unsafe-eval` 的严格 CSP + iframe `sandbox` 下完成 `<agentx-chat>`/`agentx-frame.html` 验收；矩阵扩展 Firefox 并补齐键盘/ARIA 回归。
5. **文档与全量生产交付门禁（M4）**：撰写 ADR `0305`、升版 `0.302.0-SNAPSHOT`、同步顶层文档，跑通 `verify-all.ps1 -Profile Full` + 全表备份恢复演练 + 压测基线。

## 2. 里程碑与工期总表

| 里程碑 | 任务编号 | 优先级 | 预计人日 | 演示与交付结果 |
| --- | --- | --- | ---: | --- |
| **M0 · 容器化交付与多实例安全基线** | AX-029、AX-030 | P0 | 3 | 多阶段镜像、双实例 Compose、跨实例登录限流（**V21**）、全表备份恢复演练 |
| **M1 · OIDC/SSO 与运维可观测性补齐** | AX-031、AX-032 | P0 | 4～5 | 标准 OIDC/PKCE/JWKS 登录、投递状态留痕（**V22**）、只读运维概览页、知识库元数据编辑 UI |
| **M2 · 多实例性能基准与低延迟优化** | AX-033、AX-034 | P0 | 3～4 | 双实例 + PG 16 + 10k 分块压测报告、可选 PG `LISTEN/NOTIFY` SSE 唤醒 |
| **M3 · 嵌入体验生产级验收** | AX-035 | P1 | 2 | 严格 iframe `sandbox`/CSP 零违规、Firefox 跨引擎冒烟与可访问性回归 |
| **M4 · ADR、文档与全量生产交付门禁** | AX-036 | P0 | 1～2 | ADR `0305`、`0.302.0-SNAPSHOT` 升版、文档同步、Full + 备份恢复 + 压测证据 |

总计 **13～16 人日**（全部可在本地离线 / Docker 环境验证）。

**执行约束**：

- 严格遵守 [AGENTS.md](../AGENTS.md) 中的模块依赖方向与安全不变量。
- 数据库变更只追加向前迁移（**V21 → V22**），并在 `JdbcSchemaMigrator` 登记，绝不修改已发布迁移（V1–V20）；V11 校验和保持严格检查。
- 关键设计取舍记录新 ADR（从 **`architecture/0305-*.md`** 起编号，例如 `0305-production-delivery-oidc-and-ops.md`）。
- 交付时将全部 9 个 Maven POM 升至 `0.302.0-SNAPSHOT`，同步 `README.md`、`CHANGELOG.md`、`architecture/CONFIGURATION.md` 与 `AGENTS.md`（保持 `< 20 KB`）。

---

## 3. M0 · 容器化交付与多实例安全基线（P0，3 人日）

### AX-029 · 生产级容器镜像与双实例部署模板（1.5 人日）

- **前置依赖**：无。
- **涉及模块 / 文件**：
  - 新增仓库根 `Dockerfile`（多阶段构建：Node 22 构建 `agentx-console` 产物 + Maven/JDK 17 构建 `agentx-server` fat JAR + JRE 17 slim 运行镜像，非 root 用户，内置健康检查探针，同源挂载 `agentx.console.static-dir`）。
  - 新增 `deploy/docker-compose.prod.yml`（PostgreSQL 16 + 双实例 `agentx-server` + Nginx/Caddy 反向代理模板，含 HTTPS/Cookie `Secure` 配置示例与内部网络隔离）、`deploy/.env.prod.example`（零真实密钥，仅占位符）、`deploy/README.md`（部署、滚动升级、回滚与安全基线检查清单）。
  - 新增 `scripts/verify-docker-compose.ps1`（使用临时项目名与合成测试密钥启动 Compose，校验双实例健康检查、同源静态控制台可达、经反代登录后的跨实例会话共享及 `docker compose down -v` 清理）。
- **契约与不可违背边界**：
  - 容器默认非 root 运行，禁止将 `X-AgentX-Admin-Key` 暴露给浏览器或反代 CORS；反代透传 `X-Forwarded-Proto` 且仅对 `/console` 启用 `HttpOnly`/`SameSite=Strict`/`Secure` Cookie。
  - `.env.prod.example` 与 Compose 模板严禁硬编码真实密钥或默认弱口令生产默认值（缺失必填环境变量时 fail-fast）。
  - 镜像不包含测试数据、源码、`node_modules` 或 `.git`。
- **必补测试与退出证据**：
  - [x] `docker build` 成功并验证运行进程 UID != 0。
  - [x] `scripts/verify-docker-compose.ps1` 通过：双实例 `/v1/health`（或 `/actuator/health`）200、实例 A 登录后请求实例 B 会话有效、注销后双实例均返回 401。

### AX-030 · 跨实例登录失败限流（V21）与全表备份恢复脚本修复（1.5 人日）

- **前置依赖**：无。
- **涉及模块与迁移**：
  - `agentx-persistence-jdbc`：新增迁移 **`V21__console_login_rate_limit.sql`** 并在 `JdbcSchemaMigrator` 登记。新建 `agentx_console_login_rate_limit` 表（按 `bucket_key` + `window_start_ms` 联合主键记录 `failure_count`、`expires_at`），跨 SQLite/H2/PostgreSQL 使用条件 `INSERT`/`UPDATE` 原子计数，禁止 `SELECT ... FOR UPDATE`。
  - `agentx-core` / `agentx-server`：定义 `ConsoleLoginRateLimiter` 端口与 JDBC 实现，替换 `ConsoleSessionService` 中单实例内存登录失败计数器；`bucket_key` 只保存来源标识与归一化用户名的 SHA-256 摘要，绝不存储明文密码、Cookie 或完整请求头。
  - `scripts/verify-postgres-backup-restore.ps1`：改为从 `pg_tables`（`schemaname = 'public' AND tablename LIKE 'agentx_%'`）动态发现并核对全部表行数与 schema 版本，修复当前硬编码清单停留在 V13 遗漏 V14–V20 表的缺口，并断言发现表数量覆盖 V1–V21 关键表。
- **契约与不可违背边界**：
  - 保留既有窗口上限行为（默认 5 次/5 分钟触发 `429`），成功登录后清理对应失败桶或按固定窗口自然过期。
  - 过期桶在写入/定时清理时有界删除，防止表无限增长。
- **必补测试与退出证据**：
  - [x] `JdbcConsoleLoginRateLimiterTest`（H2 + SQLite）与 `PostgresJdbcAcceptanceTest`：两个独立服务实例共享数据库，交替发起失败登录在第 N+1 次准确返回 `429`；库中不含明文用户名/密码。
  - [x] `SchemaMigrationTest`：覆盖全新库与 V20→V21 升级。
  - [x] `scripts/verify-postgres-backup-restore.ps1` 通过，打印并核对 V1–V21 **全部** `agentx_*` 表行数一致。

---

## 4. M1 · OIDC/SSO 与运维可观测性补齐（P0，4～5 人日）

### AX-031 · 标准 OIDC/SSO 控制台认证适配器（2.5～3 人日）

- **前置依赖**：AX-030（共享会话/限流基线）。
- **涉及模块**：
  - `agentx-server`：基于既有 `ConsoleAuthProvider` 扩展点新增 `OidcConsoleAuthProvider` 与 `OidcConsoleProperties`（`agentx.console.oidc.enabled=false` 默认关闭；与现有本地配置账号模式并存或按配置独占切换）。
  - 新增 `/console/api/auth/oidc/login`（发起 Authorization Code + PKCE S256 跳转）与 `/console/api/auth/oidc/callback`（校验 `state`、`nonce`、ID Token RS256/ES256 签名与 JWKS、`iss`/`aud`/`exp`/`iat`、PKCE code verifier 换取 token），通过后签发既有 V16 `sha256` 持久会话 Cookie 并写入脱敏 `AdminAuditService` 记录。
  - `agentx-console`：登录页读取公开 `/console/api/auth/config`（仅返回 `{ localEnabled, oidcEnabled, oidcDisplayName }`，严禁返回 issuer 内部地址或 client secret），按需展示“使用企业 SSO 登录”按钮。
- **契约与不可违背边界**：
  - discovery / JWKS / token HTTP 客户端必须禁重定向、限制响应体大小、设置连接/读取超时、缓存 JWKS 并在未知 `kid` 时有界刷新（防放大攻击），屏蔽上游错误正文。
  - `state`、`nonce`、`code_verifier` 必须服务端一次性存储并验证后立即作废（防 CSRF 与重放）；支持显式配置 claim→`tenantId`/`workspaceId`/`roles` 映射，非空 `RoleCatalog` 下启动与登录均严格校验映射角色。
  - ID Token / Access Token 仅服务端内存中验签与读取 claim，**绝不落库、绝不写日志、绝不下发浏览器**。
  - 严格保持管理员与独立审批人 Cookie、路由与凭据隔离；OIDC 管理员会话不得签发 `approver` token。
- **必补测试与退出证据**：
  - [x] `OidcConsoleAuthTest`（本地回环 HTTP 桩模拟 OIDC IdP + 合成 RSA JWKS）：覆盖正常 PKCE 登录、错误签名、过期 token、错误 `iss`/`aud`、`state`/`nonce` 不匹配、重放拒绝、未授权角色拒绝、注销全局失效及管理员/审批人隔离。
  - [x] `LoginView` Vitest：按 `/console/api/auth/config` 正确切换本地/OIDC 按钮显示，不泄露任何凭据字段。

### AX-032 · 投递状态留痕（V22）、只读运维概览页与知识库元数据编辑 UI（1.5～2 人日）

- **前置依赖**：无。
- **涉及模块与迁移**：
  - `agentx-persistence-jdbc`：新增迁移 **`V22__delivery_status.sql`**（`agentx_delivery_status` 表，主键 `(channel, tenant_id, workspace_id)`，记录 `last_attempt_at`、`last_success_at`、`last_status`、`consecutive_failures`、`last_error_code`，绝不记录 webhook URL、secret 或上游响应正文）。
  - `agentx-server`：在 SIEM 与告警 webhook 投递器中写入 `DeliveryStatusStore`（手动/定时投递均更新）；新增 `GET /console/api/operations/overview`（需管理员会话，只读返回数据库健康、Run/Worker/审批/知识库文档各状态计数、当前告警评估、SIEM 游标与各通道最近投递健康、有界时间窗成本汇总；绝不返回 API Key、端点 URL 或提示词正文）。
  - `agentx-console`：
    - 侧边栏新增只读“运维概览”入口与 `OperationsView.vue`（所有角色可读、401 统一跳转 `/login`）。
    - 补齐 `KnowledgeBaseDetailView.vue` 知识库元数据在线编辑表单（名称、说明、`maxParentChars`/`maxChildChars`/`overlapChars`、`allowedRoles`；仅 `platform_admin`/`workspace_admin` 可写，提交时透传 `expectedRevision`，遇 `409` 保留本地输入并提示刷新重试）。
- **契约与不可违背边界**：
  - `agentx_delivery_status.last_error_code` 只允许固定枚举/安全码（如 `HTTP_5XX`、`TIMEOUT`、`NETWORK_ERROR`、`REDIRECT_BLOCKED`）。
  - 概览接口严格限定在当前会话 `(tenant_id, workspace_id)` 作用域内（`platform_admin` 若沿用既有跨工作区边界须明确遵循服务端会话作用域，不得信任 query 参数覆盖）。
- **必补测试与退出证据**：
  - [x] `DeliveryStatusApiTest`：SIEM/告警投递成功与失败后连续失败计数正确累加/清零，响应与表中无 URL/secret/响应正文。
  - [x] `OperationsView.test.ts` 与 `KnowledgeBaseDetailView.test.ts`：覆盖概览渲染、401 跳转、知识库元数据编辑提交 `expectedRevision` 与 `409` 冲突保留本地表单状态。

---

## 5. M2 · 多实例性能基准与低延迟优化（P0，3～4 人日）

### AX-033 · 双实例 + PostgreSQL 16 + 10k 分块知识库压测基准脚本（2 人日）

- **前置依赖**：AX-029（可复用双实例启动方式）。
- **涉及模块 / 文件**：
  - 新增 `scripts/verify-load-benchmark.ps1`（使用 `agentx.runtime=contract` + `ContractEmbeddingClient` + PostgreSQL 16 容器 + 双实例 `agentx-server` + 合成语料，零外部模型费用）：
    1. **Run 并发与双 Worker 租约**：并发入队与执行（记录吞吐量、排队+完成延迟 p50/p95/p99、重复执行数必须为 0）。
    2. **SSE 首事件与终态延迟**：测量事件落库到 SSE 接收的延迟分布与 DB 轮询 QPS。
    3. **写工具审批并发决策**：并发批准/拒绝/冲突（记录 409 处理与写执行至多一次不变量）。
    4. **10,000+ 子块知识库混合检索**：测量 BM25 + 向量 + RRF 融合查询 p50/p95/p99 与 JVM 堆内存峰值，明确评估纯 JDBC Pre-Filter 方案容量边界（作为未来是否引入 `pgvector` 的客观依据）。
  - 生成脱敏 JSON 与 Markdown 报告至 `target/verification/<run>/benchmark.md`（CI 以**错误率 = 0、重复执行 = 0、越权命中 = 0** 为硬门禁，延迟指标输出基线对比而不做易抖动硬断言）。
- **退出证据**：
  - [x] `scripts/verify-load-benchmark.ps1` 端到端跑通并产出完整脱敏基准报告（不含任何 token/口令/提示词正文）。

### AX-034 · 可选 PostgreSQL `LISTEN/NOTIFY` SSE 低延迟唤醒（1～2 人日）

- **前置依赖**：AX-033（对比唤醒前后 SSE 延迟与轮询压力）。
- **涉及模块**：
  - `agentx-core` / `agentx-persistence-jdbc` / `agentx-server`：定义 `RunEventNotifier` 端口；默认仍为数据库轮询。新增配置 `agentx.events.pg-notify.enabled=false`（默认关闭）。
  - 开启且底层为 PostgreSQL 时，事件同事务提交后执行 `NOTIFY agentx_run_event, '<run_id>'`（**只传 `run_id`，严禁传事件正文、增量文本或提示词**）；服务端单一专用监听连接收到通知后唤醒等待中的 SSE 订阅立即读取持久事件表。
  - 连接断开、监听失败或非 PG 数据库（SQLite/H2）时自动降级/回退定时轮询，**不丢事件、不打断 SSE 契约**。
- **契约与不可违背边界**：
  - 严格保留“状态迁移与事件同事务落库”及 SSE “先读状态、再读事件”不变量；`NOTIFY` 仅作为延迟优化提示，绝不能替代数据库作为事件源。
- **必补测试与退出证据**：
  - [x] `PostgresJdbcAcceptanceTest` / 新增 `PgNotifyEventWakeupTest`：验证开启后 SSE 唤醒延迟明显低于轮询周期、断开监听连接后无缝回退轮询且零丢事件、SQLite/H2 自动安全降级。

---

## 6. M3 · 嵌入体验生产级验收（严格 CSP 与跨引擎）（P1，2 人日）

### AX-035 · 严格 iframe `sandbox`/CSP 审计、Firefox 冒烟与可访问性回归（2 人日）

- **前置依赖**：无。
- **涉及模块 / 文件**：
  - `embed-sdk/`：审计 `agentx-frame.html` 与 `<agentx-chat>` Shadow DOM 样式/脚本，消除任何触发严格 CSP 的内联 `<script>`/`<style>`（如需，改为外部静态文件或 Constructable Stylesheets，保证零 `unsafe-inline`、零 `unsafe-eval`）。
  - `scripts/verify-browser-embed-acceptance.ps1` / `verify-browser-embed-acceptance-matrix.ps1`：
    - 新增严格 CSP 与 iframe `sandbox="allow-scripts allow-same-origin allow-forms"` 测试场景（通过响应头下发严格 `Content-Security-Policy` 并监听 `securitypolicyviolation` 事件断言计数为 0）。
    - 矩阵扩展支持 `-FirefoxPath`（Firefox 与 Edge/Chrome 并列；未检测到 Firefox 时明确标记 `blocked` 并给出安装/传参提示，绝不静默跳过后宣称通过）。
  - `embed-sdk/test/`：补齐 `<agentx-chat>` 键盘导航、焦点管理、Escape/IME 组合输入保护及 ARIA `role`/`aria-live`/`aria-label` 属性自动化断言。
- **退出证据**：
  - [x] `embed-sdk` 单测与 tsc 全绿；严格 CSP/sandbox 浏览器验收零违规。
  - [x] 矩阵脚本输出明确区分 Edge/Chrome（`passed`）与 Firefox（`passed` 或显式 `blocked`）。

---

## 7. M4 · ADR、文档与全量生产交付门禁（P0，1～2 人日）

### AX-036 · ADR `0305`、升版 `0.302.0-SNAPSHOT` 与全量验收接线（1～2 人日）

- **前置依赖**：M0～M3 全部合入。
- **涉及模块 / 文件**：
  - 新增 `architecture/0305-production-delivery-oidc-and-ops.md`，记录容器化部署、跨实例限流、OIDC/PKCE/JWKS、投递状态留痕、PG `LISTEN/NOTIFY` 与严格 CSP 的关键取舍与安全边界。
  - 全部 9 个 Maven POM 升至 `0.302.0-SNAPSHOT`；同步更新 `README.md`、`CHANGELOG.md`、`architecture/CONFIGURATION.md`、`architecture/0035-acceptance-runbook.md` 与 `AGENTS.md`（保持 `< 20 KB`）。
  - 更新 `scripts/verify-all.ps1` 与 `scripts/verify-all.tests.ps1`，接入严格 CSP 验收、全表备份恢复脚本与新增单测。
- **退出证据**：
  - [x] `./scripts/verify-all.ps1 -Profile Full` 全绿通过（exit 0，`workspaceDirty=false`）。
  - [x] `./scripts/verify-docker-compose.ps1`、`./scripts/verify-postgres-backup-restore.ps1`（覆盖 V1–V22 全部 `agentx_*` 表）与 `./scripts/verify-load-benchmark.ps1` 均通过并留存脱敏报告。
  - [x] 全仓无残留 `0.301.0-SNAPSHOT` POM 或过期版本横幅。

---

## 8. 多人并行指派建议

| 指派包 | 包含任务 | 主要独占目录 | 预留迁移号 | 协同约定 |
| --- | --- | --- | --- | --- |
| **包 A · 容器化、限流与性能** | AX-029、AX-030、AX-033、AX-034 | `Dockerfile`、`deploy/`、`agentx-persistence-jdbc`、`scripts/verify-docker-compose.ps1`、`scripts/verify-postgres-backup-restore.ps1`、`scripts/verify-load-benchmark.ps1` | `V21` | 先交付 V21 限流与 Compose 基线，供包 B/C 联调 |
| **包 B · OIDC、投递留痕与控制台** | AX-031、AX-032 | `agentx-server/console/Oidc*`、`agentx-server/web/Console*`、`agentx-console/` | `V22` | 迁移号严格顺延（V21→V22）；先冻结 `/console/api/auth/config` 与 `/operations/overview` DTO |
| **包 C · 嵌入 CSP、跨引擎与门禁** | AX-035、AX-036 | `embed-sdk/`、`scripts/verify-browser-*`、`scripts/verify-all.*`、`architecture/0305-*` | 无 | `AX-035` 可全程并行；`AX-036` 在包 A/B 合入后收口并跑全量门禁 |

## 9. 本轮验收清单

| 验收项 | 预期结果 | 证据形式 |
| --- | --- | --- |
| 容器镜像与双实例部署 | 非 root 启动、无硬编码密钥、反代双实例会话共享与注销失效 | `docker build` + `verify-docker-compose.ps1` |
| 跨实例登录限流（V21） | 双实例交替爆破触发共享 `429`，DB 无明文口令/Cookie | H2/SQLite/PG 单测 + 迁移测试 |
| 全表备份恢复演练 | 动态核对全部 `agentx_*` 表（V1–V22）行数与版本一致 | `verify-postgres-backup-restore.ps1` |
| OIDC/SSO 登录与隔离 | PKCE+JWKS 验签、防重放/CSRF、角色校验、管理员/审批人隔离 | 本地回环 IdP 集成测试 + Vitest |
| 投递留痕与知识库编辑 UI | 失败计数脱敏留痕、只读运维概览、元数据编辑 `expectedRevision` 409 | API 测试 + Vitest |
| 双实例压测与 `LISTEN/NOTIFY` | 0 错误/0 重复/0 越权基线报告；PG 唤醒低延迟且断连回退不丢事件 | `verify-load-benchmark.ps1` + PG 实库测试 |
| 严格 CSP 与跨引擎 | 零 `securitypolicyviolation`；Edge/Chrome/Firefox 矩阵状态透明 | 浏览器矩阵脚本 + SDK 可访问性测试 |
| `verify-all.ps1 -Profile Full` | 全部必跑步骤通过、exit 0、`workspaceDirty=false` | `target/verification/<run>/summary.md` |

## 10. 本轮范围之外

- **`wl95` 真实业务试点（AX-004 / AX-009）**：等待外部测试环境地址/OpenAPI、最小权限账号、用户委派方案与真实模型 Key 就绪后独立排期。
- **RAG 扩展项（已确认选项 A 延后）**：PostgreSQL `pgvector` 原生 ANN 索引 / `tsvector` 索引、远程文档解析器适配器（WeKnora `docreader` / Docling / OCR / VLM 图片理解）——待 `AX-033` 10k+ 分块基准报告出炉后再按瓶颈评估。
- 多 Agent 编排、可视化工作流、跨会话长期记忆、完整计费/账单结算与在线用户自助注册中心。

---

## 11. 交付记录（v0.302，2026-12-29）

全部 AX-029～AX-036 已交付并通过验收：

- **Full 门禁**：`0a80119` 上 `./scripts/verify-all.ps1 -Profile Full` 14/14 通过（exit 0，`workspaceDirty=false`），报告 `target/verification/20261229-110830-301adac1/summary.md`；Maven 500 项（PG 实库 500/500，默认本地 11 项 PG 门控跳过）、控制台 Vitest 47/47、`embed-sdk` 41/41、Node 宿主、PG 16 实库、28 张表备份恢复、MCP SDK、管理观测、严格 CSP 浏览器矩阵与控制台 E2E 全绿。
- **容器与部署**：`docker build` 成功；`scripts/verify-docker-compose.ps1` 19/19 通过（非 root、镜像仅运行时产物、缺密钥 fail-fast、双实例健康、经反代登录后 A/B 会话共享、共享第 6 次失败登录 429、注销后双实例 401、`down -v` 清理），报告摘要见 `target/verification/docker/20261229-110158-8cbc97c2/summary.md`。
- **迁移与备份恢复**：V21/V22 已在 `JdbcSchemaMigrator` 登记并通过 `SchemaMigrationTest` 全新库与 V20→V21、V21→V22 升级；`verify-postgres-backup-restore.ps1` 动态发现 **28** 张 `agentx_*` 表，覆盖 V1–V22 必需清单，恢复后 schema 版本 22、行数一致。
- **OIDC/SSO**：`OidcConsoleAuthTest` 11 项与 `LoginView.test.ts` 4 项通过；本地回环 IdP + 合成 RSA/EC JWKS 覆盖正常登录、错误签名、过期、错误 iss/aud、state/nonce 不匹配、重放、未授权角色、注销失效与管理员/审批人隔离。
- **投递健康与概览/知识库 UI**：`DeliveryStatusApiTest`、`OperationsView.test.ts`、`KnowledgeBaseDetailView.test.ts`（含 expectedRevision 提交与 409 保留输入）通过。
- **压测与低延迟**：`verify-load-benchmark.ps1` 对 0.302 JAR 通过，硬门禁 errorRate=0 (0/180)、duplicateExecutions=0、unauthorizedHits=0；11,200 子块混合检索 p50/p95/p99 796/1365/1453 ms、JVM 堆峰值 254.6 MB，报告 `target/verification/20261229T110229Z-ac82daf9/benchmark.md`。已识别 JDBC Pre-Filter `maxCandidates=5000` 在 11,200 子块仅覆盖 44.6%，作为后续 `pgvector`/`tsvector` 评估依据。`PgNotifyEventWakeupTest`/`PostgresRunEventNotifierTest` 在 PostgreSQL 16 实库通过，SQLite/H2 回退测试通过。
- **嵌入验收**：`embed-sdk` 41 项测试与 typecheck 通过；Edge 与 Chrome 均通过 `baseline,strict-csp`（无 `unsafe-inline`/`unsafe-eval`，`securitypolicyviolation=0`）且 `axTreeSemantics=true`/`a11ySemantics=true`；本机未安装 Firefox，矩阵按约定显式输出 `blocked` 与安装/`-FirefoxPath` 提示（非静默跳过）。
- **ADR 与文档**：新增 `architecture/0305-production-delivery-oidc-and-ops.md`；同步 README、CHANGELOG、CONFIGURATION、验收手册、ROADMAP、AGENTS 与 console/embed-sdk README；全仓 POM 均为 `0.302.0-SNAPSHOT`，控制台侧栏横幅为 `v0.302`。