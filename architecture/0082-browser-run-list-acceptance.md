# ADR 0082：真实浏览器验收覆盖运行列表

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0076](0076-browser-list-sessions-acceptance.md)、[ADR 0080](0080-session-run-list-pagination.md)、[ADR 0081](0081-embed-sdk-run-list.md)

## 背景

v0.80/v0.81 增加服务端和 SDK 的运行列表。与 v0.76 的会话列表验收一致，真实浏览器跨 origin 也应确认 `listRuns` 的路径、返回与 cursor header 可读，而不是只依赖 Node 单测。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在真实 SDK flow 的 `listSessions` 后调用 `client.listRuns(session.sessionId, {limit:50})`，必须返回包含 `started.runId` 的 items；不传 cursor，返回结果只输出 `runsListed=true`。
- 与既有 listSessions/listEvents 共用同一浏览器/临时 SQLite/静态 origin/profile，finally 清理、敏感值扫描与公开 API 边界不变；不新增服务端/DB/权限/CORS 变化。
- 仍只为基础 smoke，不宣称跨浏览器矩阵、严格 iframe sandbox/CSP 或完整可访问性验收；无 Maven 计数变化。

## 验证

- 重新构建 0.81.0 server jar 后运行 `scripts/verify-browser-embed-acceptance.ps1`（headless Edge + CDP）：`BROWSER SDK ACCEPTANCE PASSED`、`runsListed=true`、`sessionsListed=true`、`a11ySemantics=true`、`lastSequence=7`、theme `#111827`。SDK `run_6807049e50664a76b859cae9f0779b36`、chat `run_809e7325435d4456af93d42e968f24f5`、iframe `run_e203c7c59dd44dfa87d6c812a3bcb57c`。
- Node 仍 14 通过；Maven 未改：**306 run / 302 pass / 4 skipped**；PostgreSQL 16 **306/306**。
