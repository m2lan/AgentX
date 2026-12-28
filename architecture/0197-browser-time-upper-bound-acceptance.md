# ADR 0197：真实浏览器时间上界过滤验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0195](0195-run-list-created-before.md)、[ADR 0196](0196-session-list-updated-before.md)

## 背景

v0.195/196 增加了 run `createdBefore` 与 session `updatedBefore` 严格上界，并通过默认 Maven/H2、SDK 单测与真实 PostgreSQL 16 验收。v0.197 在真实无头浏览器 smoke 中补验 SDK 公开查询路径，覆盖近期窗口包含、旧窗口排除与非法时间戳 400。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 session updatedAfter 检查后增加：
  - `listSessions({updatedAfter:now-5m,updatedBefore:now+1h,limit:50})` 必须包含刚创建的 session；
  - `listSessions({updatedBefore:now-5m,limit:50})` 不得包含刚创建的 session；
  - 非法 `updatedBefore='not-a-time'` 捕获 error 断言 400 `invalid_request`。
- 在 run createdAfter 检查后增加：
  - `listRuns(sessionId,{status:'succeeded',createdAfter:now-5m,createdBefore:now+1h,limit:50})` 必须包含 `started.runId`；
  - `listRuns(sessionId,{createdBefore:now-5m,limit:50})` 不得包含 `started.runId`；
  - 非法 `createdBefore='not-a-time'` 断言 400 `invalid_request`。
- 报告新增 `sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`。仅验收无生产/API/DB 改动；临时服务/SQLite/loopback/profile finally 清理。时间窗口只用合成当前时间，不打印 token/secret。

## 验证

- 0.196 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`、`sessionsUpdatedAfterFiltered=true`、`runsCreatedAfterFiltered=true`、`sessionsTitleFiltered=true`、`runsStatusFiltered=true`、`chatIdempotencyReplayed=true`、`chatIdentityGetters=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0197.log`（脚本未保留 run ID 行）。
- 无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.196 **326/326**（端口 55511）保持。
