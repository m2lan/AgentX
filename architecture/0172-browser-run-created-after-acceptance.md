# ADR 0172：真实浏览器运行 createdAfter 过滤验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0171](0171-run-created-after-filter.md)、[ADR 0170](0170-browser-session-updated-after-acceptance.md)

## 背景

v0.171 在真实服务测试与 SDK 测试覆盖 run createdAfter；v0.172 在真实 headless 浏览器 smoke 中通过当前 Echo run 验证 status+时间下界组合、未来下界排空与畸形参数错误码。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 runs status 检查后调用 `listRuns(sessionId,{limit:50,status:'succeeded',createdAfter:new Date(Date.now()-300000).toISOString()})` 断言包含本次 run；调用未来 `Date.now()+3600000` 的 createdAfter 断言空数组；调用 `createdAfter:'not-a-time'` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `runsCreatedAfterFiltered=true`。
- 使用浏览器当前时间作 smoke 水印，仅验证近期 run 与未来排空；严格毫秒边界与 JDBC/H2 SQL 由 v0.171 测试覆盖。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.171.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_d71bdf4bba7947799703e5e33dcf4851`、`chatRun=run_ec38679562af4da2a507653f7f118d89`、`iframeRun=run_b19bbcaad9834bc6979c48a399d3568f`，`runsCreatedAfterFiltered=true`、`runsStatusFiltered=true`、`sessionsUpdatedAfterFiltered=true`、`approvalToolNameFiltered=true`、`eventsAfterFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0172.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.171 生产代码，端口 55503）适用，Node 仍 **23**。
