# ADR 0203：真实浏览器 owned run 列表验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0202](0202-owned-runs-list.md)、[ADR 0197](0197-browser-time-upper-bound-acceptance.md)

## 背景

v0.202 新增公开 `GET /v1/runs` 与 SDK `listOwnedRuns`；单测/服务/H2/PostgreSQL 已通过。v0.203 在真实无头浏览器 + Echo 服务 smoke 中补走 SDK→公开 API 的跨 session owned run 列表路径。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 run createdBefore 检查后调用：
  `client.listOwnedRuns({limit:50,status:'succeeded',createdAfter:now-5m,createdBefore:now+1h})`，断言 `items` 包含 `started.runId`；再调用 `listOwnedRuns({limit:50,createdBefore:'not-a-time'})` 捕获并断言 400 `invalid_request`。报告新增 `ownedRunsListed=true`。
- 只验证 SDK 公开路径与真实服务；无生产/API/DB 改动；临时服务/SQLite/loopback/CORS/profile finally 清理。

## 验证

- 0.202 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`ownedRunsListed=true`、`runsCreatedBeforeFiltered=true`、`sessionsUpdatedBeforeFiltered=true`、`chatIsSendingState=true`、`chatIdempotencyReplayed=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0203.log`（脚本未保留 run ID 行）。
- 无 Java 改动：Maven 沿用 v0.202 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.202 **326/326**（端口 55512）保持。
