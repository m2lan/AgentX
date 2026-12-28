# ADR 0170：真实浏览器会话 updatedAfter 过滤验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0169](0169-session-updated-after-filter.md)、[ADR 0160](0160-browser-title-filter-invalid-acceptance.md)

## 背景

v0.169 在真实服务测试与 SDK 测试覆盖 updatedAfter；v0.170 在真实 headless 浏览器 smoke 中通过当前 Echo session 验证 title+时间下界组合、未来下界排空与畸形参数错误码。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 title 校验后调用 `listSessions({limit:50,title:'SDK ACCEPTANCE',updatedAfter:new Date(Date.now()-300000).toISOString()})` 断言包含本次 session；调用未来 `Date.now()+3600000` 的 updatedAfter 断言空数组；调用 `updatedAfter:'not-a-time'` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `sessionsUpdatedAfterFiltered=true`。
- 时间下界使用浏览器当前时间作为 smoke 水印，仅验证近期会话与未来排空；严格毫秒边界与 JDBC/H2 SQL 由 v0.169 测试覆盖。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.169.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_1aab1292105447598bcff84bda30fbd9`、`chatRun=run_c038126ae2484436a3e611dd63bcec8b`、`iframeRun=run_03e9472fbe3146f6a09876a307ed7288`，`sessionsUpdatedAfterFiltered=true`、`sessionsTitleFiltered=true`、`approvalToolNameFiltered=true`、`eventsAfterFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0170.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.169 生产代码，端口 55502）适用，Node 仍 **23**。
