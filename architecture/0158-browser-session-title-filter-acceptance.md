# ADR 0158：真实浏览器会话 title 过滤验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0157](0157-session-title-filter.md)、[ADR 0155](0155-browser-events-after-acceptance.md)

## 背景

v0.157 已实现服务/存储/SDK title 过滤，Node 测试验证 query；v0.158 在真实 headless 浏览器 smoke 中验证实际服务响应和 SDK query 组合。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在基础 listSessions 后调用：
  - `listSessions({limit:50,title:'SDK ACCEPTANCE'})`：断言包含本次 sessionId，且返回的每个标题 lowercase 都包含 `sdk acceptance`；
  - `listSessions({limit:50,title:'no-such-browser-session-title'})`：断言空数组。
- 报告新增 `sessionsTitleFiltered=true`。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产代码/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.157.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_db40d50111e8449b90ed4bdadb505aea`、`chatRun=run_ba39fc390c7e4865ba1390d6fa277ff2`、`iframeRun=run_b970f8210ffc4c899730278c9f93934e`，`eventsAfterFiltered=true`、`sessionsListed=true`、`sessionsTitleFiltered=true`、`runsListed=true`、`runsStatusFiltered=true`、`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0158.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55498）适用，Node 仍 **23**。
