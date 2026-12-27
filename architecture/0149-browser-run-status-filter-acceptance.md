# ADR 0149：真实浏览器 run status 过滤验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0148](0148-session-run-status-filter.md)、[ADR 0143](0143-browser-ime-enter-acceptance.md)

## 背景

v0.148 的 status 过滤已有服务和 SDK 测试，v0.149 在既有真实 headless 浏览器验收页中通过 SDK 验证实际 HTTP 查询和 JSON 结果。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 SDK 成功 run 后加两次 `client.listRuns(session.sessionId,{limit:50,status:...})`：`succeeded` 必须包含本次 run 且所有 item.status 都为 succeeded；`failed` 必须返回空数组。
- 报告新增 `runsStatusFiltered=true`。仍只走公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产代码/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.148.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_8cab7db4ca0c4ad29791e2077252f727`、`chatRun=run_b3713912260644b08eab7850ae6e60d7`、`iframeRun=run_db78265f371a4d9da92e8b44d0c74c7a`，`runsListed=true`、`runsStatusFiltered=true`、`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0149.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55495），Node 仍 **23**。
