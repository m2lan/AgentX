# ADR 0184：真实浏览器事件 limit 续页验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0183](0183-run-events-limit.md)、[ADR 0174](0174-browser-run-event-type-acceptance.md)

## 背景

v0.183 的服务与 SDK 测试覆盖 events limit；v0.184 在真实 headless 浏览器 smoke 中通过 Echo run 的持久化事件验证限页、用最后 sequence 作为 after 续取及零 limit 拒绝。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 events type 检查后调用 `listEvents(runId,{type:'message.delta',limit:1})` 断言恰好一条 delta；再用该事件 sequence 作为 after、带同 type 调用 `listEvents`，断言返回 `counts['message.delta']-1` 条、全部为 delta 且 sequence 严格更大；`listEvents(runId,{limit:0})` 捕获 error.status/code 断言 400/`invalid_request`；报告新增 `eventsLimitFiltered=true`。
- 仅验证公共 events 查询，不新增事件/字段/权限；临时服务/SQLite/loopback/临时浏览器 profile finally 清理；无生产/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.183.0-SNAPSHOT.jar` exit 0：`iframeRun=run_e198c8647abf4da7b08f02d7c2869f61`（脚本日志未保留 sdkRun/chatRun 行），`eventsLimitFiltered=true`、`eventsTypeFiltered=true`、`eventsAfterFiltered=true`、`streamEventsTypeFiltered=true`、`chatIdentityGetters=true`、`latestSequence=7`（`lastSequence=7`）、`theme=#111827`，日志 `target/browser-acceptance-v0184.log`。
- 无 Java 改动：Maven 沿用 v0.183 **326/322/4 skipped**；Node/tsc 沿用 v0.183 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功 v0.175 **326/326**（端口 55505）。
