# ADR 0076：真实浏览器验收覆盖会话列表

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0062](0062-browser-embed-acceptance.md)、[ADR 0073](0073-session-list-pagination.md)、[ADR 0074](0074-embed-sdk-session-list.md)

## 背景

v0.73/v0.74 的会话列表在 Node 单测里验证了 query/cursor，但真实浏览器跨 origin 还要验证 CORS exposed header 和 fetch 行为。v0.76 在既有无头 Edge smoke 中加一段只读查询。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 SDK `listEvents` 后调用 `AgentXEmbedClient.listSessions({limit:50})`，必须返回包含已创建 `session.sessionId` 的 items；不改变 token、scope、server API 或测试超时预算。
- 页面通过结果行 `sessionsListed=true` 输出非敏感证据；浏览器 harness 的敏感值扫描/结果状态校验不变，仍只允许公开 API，临时 SQLite/静态 origin/浏览器 profile finally 清理。
- 仍不宣称跨浏览器矩阵、严格 iframe sandbox/CSP、可访问性或真实外部 MCP 验收；无 Java/DB 变化，不新增 Maven 计数。

## 验证

- 重新构建当时版本 server jar 后运行 `scripts/verify-browser-embed-acceptance.ps1`：`BROWSER SDK ACCEPTANCE PASSED`、`sessionsListed=true`、`lastSequence=7`、theme `#111827`、reply `AgentX echo: hello browser sdk`；SDK `run_1fd3a5caf88044f39fb6f60c161fd750`、chat `run_e8efc104e0be4843b19eb84b7a169e1e`、iframe `run_e87d9dda05f44380b6def74c405ce297`。
- Node 总 12 通过；Maven 未改：**304 run / 300 pass / 4 skipped**；PostgreSQL 16 **304/304**。
