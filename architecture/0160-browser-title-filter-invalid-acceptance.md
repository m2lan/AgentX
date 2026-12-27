# ADR 0160：真实浏览器空白 title 过滤验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0157](0157-session-title-filter.md)、[ADR 0158](0158-browser-session-title-filter-acceptance.md)

## 背景

v0.157 的服务测试验证空白 title 返回 400；v0.160 在真实 headless 浏览器 smoke 中通过 SDK 验证实际 HTTP 状态与公共错误码。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在合法 title 过滤断言后调用 `client.listSessions({limit:50,title:'   '})`，捕获 error 的 `status`/`code`，断言 400 与 `invalid_request`；报告新增 `sessionsTitleInvalidRejected=true`。
- 仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.159.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_9b0a18d0a4ea4bd59571c786b58ce858`、`chatRun=run_6dc54dffaff2405d8712c153a3c7d6cd`、`iframeRun=run_b616a5f445e9423a8dca39bdcad460b9`，`sessionsTitleFiltered=true`、`sessionsTitleInvalidRejected=true`、`eventsAfterFiltered=true`、`runsStatusFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0160.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.157 生产代码，端口 55498）适用，Node 仍 **23**。
