# AgentX 管理控制台（试点）

Vue 3 + TypeScript + Vite 的独立试点前端，由 AgentX 服务端从 `agentx.console.static-dir` 提供静态产物。控制台默认关闭，不是完整 RBAC/SSO 后台。

## UI 组件

页面使用 Vue 3 单文件组件、原生表单控件与自写 CSS 设计系统（`src/styles.css`），**没有引入 Element Plus 或其他第三方 UI 组件库**。通用交互在 `App.vue`、`DebugPanel.vue` 与 `views/*.vue` 中实现；这样产物体积更小，视觉和可访问性行为也完全可控。布局遵循管理后台信息架构：固定左侧导航、顶部上下文栏、页面标题与操作区、表格/表单工作区；采用中性浅灰背景、白色内容面、6px 小圆角、紧凑字号和单一主色，不使用渐变光晕、装饰性大卡片或英文眉题。Agent 列表通过弹窗新建，详情页按“配置与发布 / 版本历史 / 调试”分栏。

## 开发与检查

要求 Node 22+。

```powershell
cd agentx-platform/agentx-console
npm ci
npm test          # Vitest 组件/API 测试
npm run typecheck # vue-tsc --noEmit
npm run build     # 产物在 dist/
```

本地开发可运行 `npm run dev`；Vite 将 `/console/api` 与 `/v1` 代理到 `AGENTX_CONSOLE_DEV_BACKEND`（默认 `http://127.0.0.1:8080`），生产由服务端同源提供。

## 启动服务端（默认关闭）

在仓库根目录构建服务端后，用环境变量启用；口令必须是随机值（至少 12 字符），不要写入源码或提交：

```powershell
$env:AGENTX_SIGNING_SECRET = '<set-in-local-env-at-least-32-bytes>'
$env:AGENTX_ADMIN_KEY = '<set-in-local-env-at-least-24-chars>'
$env:AGENTX_CONSOLE_ENABLED = 'true'
$env:AGENTX_CONSOLE_STATIC_DIR = '<absolute path>/agentx-console/dist'
$env:AGENTX_CONSOLE_ADMIN_USERNAME = 'pilot-admin'
$env:AGENTX_CONSOLE_ADMIN_PASSWORD = '<random pilot admin password>'
$env:AGENTX_CONSOLE_TENANT_ID = 'tenant-local'
$env:AGENTX_CONSOLE_WORKSPACE_ID = 'workspace-local'

# 可选：独立审批人（与管理员不同身份；不配置时审批入口隐藏）
$env:AGENTX_CONSOLE_APPROVER_USERNAME = 'pilot-approver'
$env:AGENTX_CONSOLE_APPROVER_PASSWORD = '<random approver password>'
$env:AGENTX_CONSOLE_APPROVER_TENANT_ID = 'tenant-local'
$env:AGENTX_CONSOLE_APPROVER_WORKSPACE_ID = 'workspace-local'
$env:AGENTX_CONSOLE_APPROVER_AGENT_ID = 'support-assistant'
$env:AGENTX_CONSOLE_APPROVER_EXTERNAL_USER_ID = 'approver-local'

java -jar agentx-server\target\agentx-server-0.299.0-SNAPSHOT.jar
# 浏览器访问 http://127.0.0.1:8080/console/
```

会话 Cookie 为 HttpOnly、SameSite=Strict、Path=/console；HTTPS 或 `AGENTX_CONSOLE_COOKIE_SECURE=true` 时 Secure。写请求需同源 Origin 与会话内 CSRF token；管理员与审批人使用不同 Cookie。会话经 V16 `agentx_console_session` 持久化（`session_id` 仅存 Cookie 的 `sha256` 摘要），多实例共享、注销全局失效，默认 30 分钟过期。登录失败限流自 v0.302 起由 V21 `agentx_console_login_rate_limit` 跨实例共享（默认 5 次/5 分钟，第 6 次 429，桶键仅 SHA-256 摘要）。

v0.302 新增：可选 OIDC/SSO 管理员登录（`agentx.console.oidc.enabled=false` 默认关闭；`exclusive=true` 关闭本地管理员口令登录，独立审批人不受影响）、只读“运维概览”页面（对接 `GET /console/api/operations/overview`，所有管理员角色可读，401 跳转登录）以及知识库详情页元数据在线编辑（`expectedRevision` 乐观锁，409 保留本地输入并提示刷新重试）。登录页读取公开的 `/console/api/auth/config` 切换本地表单与“使用企业 SSO 登录”入口，不获取任何 issuer/secret 字段。

`AGENTX_CONSOLE_ACCEPTANCE_ENABLED=true` 只用于本地浏览器验收，会注册审批种子接口，不执行写工具；生产保持默认 false。`agentx.runtime=contract` 只是验收用确定性运行时，不是语言模型。

## 真实浏览器验收

```powershell
cd agentx-platform
npm --prefix agentx-console ci
npm --prefix agentx-console run build
./scripts/verify-console-acceptance.ps1 `
  -ServerJar agentx-server\target\agentx-server-0.299.0-SNAPSHOT.jar `
  -NodePath 'D:\project\nvm\v22.17.1\node.exe'
```

脚本启动本地官方 MCP SDK 对端和真实服务端（临时 SQLite/密钥），用真实无头 Edge/Chrome 验证登录、空列表、创建草稿、只读工具绑定、发布 v1/v2、双窗口修订冲突、固定版本调试（提示词摘要/工具集合）、取消、刷新后事件回放、审批人拒绝/批准和注销重放；finally 清理服务端、MCP 进程、浏览器 profile 与临时数据库。输出不包含口令或 token。完整说明见 [服务端 README](../README.md) 与 [ADR 0299](../architecture/0299-agent-configuration-and-console.md)。

## 当前边界

- 只允许绑定只读工具；写工具继续由服务端审批门禁管理，编辑器不提供写工具勾选。
- 首版只有一个服务端模型引用 `default`；浏览器不接触模型端点、密钥或管理员 API Key。
- 没有 Agent/版本删除、完整 RBAC/SSO、在线编辑连接器配置、真实 ERP 写入或生产部署承诺。
