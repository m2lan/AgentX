# ADR 0155：真实浏览器 events after 验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0154](0154-run-events-after-query.md)、[ADR 0149](0149-browser-run-status-filter-acceptance.md)

## 背景

v0.154 已实现公开 events after 与 SDK 参数，Node 测试覆盖查询路径；v0.155 在真实 headless 浏览器 smoke 中验证实际服务响应只返回尾部事件及尾后空结果。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在成功 run 的 listEvents 之后新增：
  - `client.listEvents(started.runId,{after:lastSequence-1})` 必须是长度 1 的数组，唯一元素 sequence=lastSequence、type=run.completed；
  - `client.listEvents(started.runId,{after:lastSequence})` 必须是空数组。
- 报告新增 `eventsAfterFiltered=true`。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产代码/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.154.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_06c225663a26448791f0c7645cb71bcc`、`chatRun=run_b4c53e62451d413daa0bd30db39fb027`、`iframeRun=run_d3a7092cc8b2431fa5374a00cda27745`，`lastSequence=7`、`eventsAfterFiltered=true`、`runsListed=true`、`runsStatusFiltered=true`、`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0155.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55497）适用，Node 仍 **23**。
