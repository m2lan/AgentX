# ADR 0205：真实浏览器 events 分页响应头验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0204](0204-run-events-next-after-header.md)、[ADR 0184](0184-browser-events-limit-acceptance.md)

## 背景

v0.204 新增 `X-AgentX-Run-Event-Next-After`（仅截断时）与 SDK `listEventsPage`，并加入 CORS exposedHeaders。v0.205 在真实无头浏览器验证跨 origin 可读、`nextAfter` 续页及末页 `null`。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在既有 listEvents limit 检查后：
  - `client.listEventsPage(started.runId,{type:'message.delta',limit:1})` 断言 `items.length===1`、类型 delta、`nextAfter===items[0].sequence`；
  - 再次 `listEventsPage({type:'message.delta',after:deltaPage.nextAfter})` 断言返回 `counts['message.delta']-1` 条、sequence 均大于上一游标、`nextAfter===null`；
  - 报告新增 `eventsPageCursor=true`。
- 复用真实 Echo 临时服务/SQLite/loopback/CORS/profile finally 清理；仅验收，无生产/API/DB 改动。

## 验证

- 0.204 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整 node 输出保存于 `target/browser-acceptance-v0205-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_d61be5817f8140bb8ba7880c97f2536e`、`chatRun=run_e86e62942eee441d824e496e8f55dc13`、`iframeRun=run_11de388b9dc944b388065e7b5d585a5d`、`sdkEvents={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`eventsPageCursor=true`、`eventsLimitFiltered=true`、`ownedRunsListed=true`、`chatIsSendingState=true`、`chatIdempotencyReplayed=true`、`theme=#111827`、`browser=headless-windows`。`target/browser-acceptance-v0205.log` 为脚本仅保留的末 30 行片段，故完整证据以 `-full.log` 为准。
- 无 Java 改动：Maven 沿用 v0.204 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.204 **326/326**（端口 55513）保持。
