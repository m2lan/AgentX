# 0305 · 生产交付、OIDC 与企业级运维加固

- 日期：2026-12-29
- 状态：已接受
- 版本：v0.302（schema V21/V22）
- 范围：AX-029～AX-036

## 背景

v0.301 已具备知识库、混合检索、多模型路由与控制台 RBAC，但距离可重复的生产交付仍缺：
容器化与非 root 运行、跨实例共享的控制台登录限流、标准 OIDC/SSO、投递健康留痕与只读运维概览、
PostgreSQL `LISTEN/NOTIFY` 低延迟 SSE 唤醒、严格 CSP/iframe sandbox 嵌入验收与 Firefox 跨引擎证据。
本轮按“选项 A（范围紧凑）”继续暂挂 `wl95` 真实业务试点与 `pgvector`/远程解析器，围绕 M0～M4 加固。

## 决策 1：多阶段镜像与双实例 Compose

- 镜像为三段构建：Node 22 构建 `agentx-console/dist` → Maven/JDK 17 构建 `agentx-server` fat JAR →
  `eclipse-temurin:17-jre-jammy` 运行镜像，仅安装 `curl` 作为健康检查探针。
- 运行阶段以 UID/GID `10001` 非 root 运行，只复制 fat JAR 与控制台静态产物；镜像不含源码、测试、
  `node_modules` 或 `.git`（`.dockerignore` 同时排除构建上下文噪声）。`HEALTHCHECK` 探测 `/healthz`。
- `deploy/docker-compose.prod.yml`：PostgreSQL 16 + `agentx-a`/`agentx-b` 双实例 + Caddy 反代。
  仅反代发布端口；数据库与实例只在 `internal: true` 的 `backend` 网络可达；实例 `cap_drop: ALL`、
  `no-new-privileges`、优雅停机。
- Caddy：`tls internal`（生产 README 要求替换正式证书）、显式 `X-Forwarded-Proto: https`、
  SSE 不缓冲、双实例轮询；Compose 设置 `SERVER_FORWARD_HEADERS_STRATEGY=framework` 使同源校验与
  `Secure` Cookie 在反代后正确判定。模板只接受来自 `deploy/.env` 的必填变量，缺失即 fail-fast。
- `.env.prod.example` 必填密钥全部留空，不含真实密钥或弱默认口令；`AGENTX_ADMIN_KEY` 仅服务端持有，
  不进入浏览器、反代或 CORS。
- `scripts/verify-docker-compose.ps1` 使用临时项目名与随机合成密钥：校验缺密钥 fail-fast、镜像内容、
  双实例非 root 与健康检查、同源控制台、经反代登录后两个实例共享会话、共享登录限流第 6 次 `429`、
  注销后双实例 `401`，最后 `docker compose down -v` 清理。

## 决策 2：跨实例登录失败限流（V21）

- 新增 `agentx_console_login_rate_limit`（主键 `bucket_key + window_start_ms`，记录 `failure_count`、
  `expires_at`），由 `JdbcConsoleLoginRateLimiter` 实现 `ConsoleLoginRateLimiter` 端口。
- 计数使用条件 `UPDATE` + `INSERT` 竞争回退 `UPDATE`，不使用 `SELECT ... FOR UPDATE`，SQLite/H2/
  PostgreSQL 共用代码；固定窗口默认 5 次/5 分钟，第 6 次由配额判定返回 `429`，成功登录清除本桶。
- `bucket_key` 为“登录类型 + 归一化用户名”的 SHA-256，仅存摘要；数据库不保存明文用户名、口令、
  Cookie 或请求头。过期桶在写入时以单批最多 50 行有界清理。
- 会话仍由 V16 `agentx_console_session` 持久化，`session_id` 只存 Cookie 的 `sha256` 摘要。

## 决策 3：标准 OIDC（Authorization Code + PKCE S256 + JWKS）

- `OidcConsoleProperties`（`agentx.console.oidc.*`，默认关闭）配置 issuer、client、redirect、claim
  映射、角色值映射、超时/响应上限/JWKS 缓存/未知 kid 冷却时间与状态 TTL。`exclusive=true` 时关闭
  本地管理员口令登录；独立审批人 Cookie/登录不受影响。
- `OidcConsoleAuthProvider`：`state`/`nonce`/`code_verifier` 仅服务端一次性内存保存，有 TTL 与数量
  上界；回调在发起任何网络调用前原子消费 `state`，因此重放必然失败。PKCE 使用 S256，挑战为
  verifier 的 SHA-256 base64url。
- `OidcProviderClient`：discovery/token/JWKS HTTP 客户端禁止重定向、连接与请求超时、响应体有界读取；
  JWKS 短时缓存，未知 `kid` 仅在冷却窗口内强制刷新一次，避免攻击者驱动放大请求；上游响应正文、
  token 与异常详情不出现在日志、错误文案或响应中。
- ID Token 仅支持 `RS256`/`ES256`；拒绝 `crit`/`jku`/`x5u`/`jwk` 头，按 discovery 的 JWKS 验签；
  校验 `iss`/`aud`/`exp`/`iat`/`nbf`/`nonce`/`sub`。Access Token 与 ID Token 仅在内存中参与一次
  回调处理，不落库、不写日志、不下发浏览器。会话 Cookie 仍为既有 `HttpOnly`、`SameSite=Strict`、
  `Path=/console`，HTTPS/强制时 `Secure`。
- 回调成功后通过 `ConsoleSessionService.loginVerifiedAdmin` 复用 V16 会话创建与脱敏审计，只建立
  `ADMIN` 会话；管理员会话永远不能访问审批人路由或签发 `approver` token。
- 角色解析：`roles` claim（或配置的 claim 名）为字符串/数组；可将 IdP 值经 `role-mappings` 映射为
  `platform_admin`/`workspace_admin`/`auditor`/`approver`。映射值在启动时、登录解析结果在登录时都
  必须通过控制台角色集合与非空 `RoleCatalog` 校验；否则启动失败或 `403`。
- `/console/api/auth/config` 只返回 `{ localEnabled, oidcEnabled, oidcDisplayName }`；`LoginView`
  按该公开配置显示本地表单与“使用企业 SSO 登录”。不含 issuer/client secret/JWKS 等字段。
- 已知边界：待完成登录事务保存在单个实例内存中，多实例部署需会话粘滞或后续引入共享一次性存储；
  本轮不引入在线用户目录/自助注册。

## 决策 4：投递健康留痕（V22）与只读运维概览

- `agentx_delivery_status` 主键 `(channel, tenant_id, workspace_id)`，字段仅时间戳、固定状态
  (`SUCCESS`/`FAILURE`)、连续失败计数与固定 `last_error_code` 枚举（`HTTP_4XX`/`HTTP_5XX`/
  `TIMEOUT`/`NETWORK_ERROR`/`REDIRECT_BLOCKED`/`INTERNAL_ERROR`）。CHECK 约束保证只写入安全枚举，
  绝不记录 URL、secret 或上游响应正文。
- SIEM 手动（按 actor 作用域）与调度（按固定 schedule 作用域）投递均更新状态；失败类别按 HTTP
  状态或传输异常映射。告警 webhook 为全局评估通道，使用固定 `*/*` 系统作用域记录，概览中以
  `systemScoped=true` 标记且不携带任何租户数据。
- `GET /console/api/operations/overview` 需要已认证控制台管理员会话（所有管理员角色可读），
  租户/工作区只取自服务端会话，任何 query 参数都不能覆盖。返回数据库健康、当前作用域 Run/
  审批/知识库文档各状态计数、Worker 租约计数（活跃/过期/排队，AgentX 没有独立 worker 注册表）、
  当前内存告警评估、SIEM 游标是否存在/租约状态/更新时间（不返回游标 token）、各通道投递健康、
  最近 24 小时有界成本汇总（按 run 归属过滤到当前作用域）。
- 错误文本、API Key、端点 URL、提示词/参数/回复正文均不出现在概览响应中；`JdbcModelCostSummaryStore`
  新增作用域聚合重载，旧全局汇总仍供 admin-key 报表使用。
- 控制台新增只读“运维概览”页面与导航入口（所有管理员角色可见，401 清空会话并跳转登录），以及
  知识库元数据在线编辑表单（名称/说明/分块参数/`allowedRoles`；仅 `platform_admin`/`workspace_admin`
  显示保存；提交携带 `expectedRevision`；409 时保留本地输入并提示刷新重试）。

## 决策 5：可选 PostgreSQL `LISTEN/NOTIFY` SSE 唤醒

- `agentx-core` 定义 `RunEventNotifier` 端口；事件事务内通过 `SELECT pg_notify('agentx_run_event', ?)`
  发送且 payload 只含 `run_id`，由 PostgreSQL 事务语义保证仅在提交后送达；NOTIFY 失败不影响事件落库。
- 默认仍为数据库轮询（`agentx.events.pg-notify.enabled=false`）。启用且底层确为 PostgreSQL 时，
  服务端维护单一专用 LISTEN 连接（守护线程 + 有界退避重连），收到通知后通过进程内代际唤醒总线
  唤醒 SSE 泵；SSE 仍严格先读状态、再读持久事件，不把通知当事件源。
- 非 PostgreSQL（SQLite/H2）、监听断连或启动失败自动退化/回退轮询，零事件丢失、SSE 契约不变；
  通知只传 `run_id`，不传事件正文/增量/提示词。单实例内另一 worker 的写入通过同进程唤醒总线生效。
- 测试：`RunEventNotifierTest`、`RunEventWakeupTest`、`PgRunEventListenerTest`、`PgNotifyDegradeTest`、
  `RunEventStreamWakeupTest`（H2 轮询/唤醒），以及受 `AGENTX_PG_TEST_URL` 门控的
  `PostgresRunEventNotifierTest`、`PgNotifyEventWakeupTest`（提交/回滚、断连回退、重连恢复）。

## 决策 6：严格 CSP、iframe sandbox 与跨引擎验收

- iframe 页拆分为外部 `agentx-frame.css` + 外部模块 `agentx-frame-main.mjs`；`<agentx-chat>` 样式
  通过 Constructable Stylesheets（`adoptedStyleSheets`）注入，不再依赖内联 `<style>`/`<script>`、
  内联事件处理器或 `eval`。
- 浏览器验收新增 `strict-csp` 场景：由静态服务器下发真实严格 `Content-Security-Policy` 响应头
  （无 `unsafe-inline`/`unsafe-eval`），iframe 使用
  `sandbox="allow-scripts allow-same-origin allow-forms"`，宿主页与 iframe 各自监听
  `securitypolicyviolation` 并断言计数为 0。
- 矩阵扩展 `-FirefoxPath`：Edge/Chrome 必须 `passed`；Firefox 按是否可用显式标记 `passed`/
  `blocked`（附安装/传参提示）/`failed`，绝不静默跳过或把 `blocked` 记为通过。验收不引入新 npm 依赖。
- `embed-sdk/test` 补充键盘导航/Shift+Enter/IME 保护/Escape/焦点恢复与 ARIA 语义断言，并保留原有测试。

## 测试与验收

- 单元/集成：`JdbcConsoleLoginRateLimiterTest`（H2+SQLite）、`SchemaMigrationTest`（V20→V21、
  V21→V22）、`ConsoleSessionServiceTest`、`OidcConsoleAuthTest`（回环 IdP：RS256/ES256、PKCE、
  错误签名/过期/错误 iss/aud/state/nonce、重放、无权限角色、注销、管理员/审批人隔离）、
  `DeliveryStatusApiTest`（SIEM/告警成功失败计数与脱敏、概览作用域）、`OperationsView.test.ts`、
  `KnowledgeBaseDetailView.test.ts`、`LoginView.test.ts`、`RunEventNotifierTest`/`PgNotify*` 等。
- 平台专项：`verify-docker-compose.ps1`、`verify-postgres-backup-restore.ps1`（从 `pg_tables` 动态
  发现全部 `agentx_*` 表并核对 V1–V22 覆盖）、`verify-load-benchmark.ps1`（AX-033 双实例 + PG 16 +
  10k 分块基准）、`verify-browser-embed-acceptance*.ps1`（严格 CSP/sandbox 与矩阵）。
- 门禁：`verify-all.ps1 -Profile Full` 已接入备份恢复演练与 Firefox 路径透传；浏览器矩阵包含严格
  CSP 场景。详细运行结果见 `target/verification/<run>/` 与 [验收手册](0035-acceptance-runbook.md)。
