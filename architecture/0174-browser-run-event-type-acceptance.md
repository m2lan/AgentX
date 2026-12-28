# ADR 0174：真实浏览器事件 type 过滤验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0173](0173-run-events-type-filter.md)、[ADR 0172](0172-browser-run-created-after-acceptance.md)

## 背景

v0.173 在服务/SDK 测试覆盖 events type；v0.174 在真实 headless 浏览器 smoke 中通过 Echo run 的持久化事件验证仅 delta、after+type 终态、未知类型空与空白参数错误码。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 events after 检查后调用 `listEvents(runId,{type:'message.delta'})`，断言返回数量等于 SSE 统计的 message.delta 数量且每项 type 正确；调用 `listEvents(runId,{after:lastSequence-1,type:'run.completed'})` 断言仅一条终态；调用未知类型 `no.such-browser-event` 断言空数组；`type:'   '` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `eventsTypeFiltered=true`。
- 只验证公共事件过滤，不新增事件/字段/权限；仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.173.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_87af8ec93429411886ff633d4baa814d`、`chatRun=run_33134da0e01f4087989d7b9971493ba6`、`iframeRun=run_455fea57aef6402cb96b7d8d5138993d`，`eventsTypeFiltered=true`、`eventsAfterFiltered=true`、`runsCreatedAfterFiltered=true`、`sessionsUpdatedAfterFiltered=true`、`approvalToolNameFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0174.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.173 生产代码，端口 55504）适用，Node 仍 **23**。
