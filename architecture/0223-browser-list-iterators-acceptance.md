# ADR 0223：真实浏览器会话与 run 列表迭代器验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0220](0220-embed-session-run-iterators.md)、[ADR 0218](0218-browser-iterate-events-acceptance.md)

## 背景

v0.220 新增 `iterateSessions`/`iterateRuns`/`iterateOwnedRuns`，其 mock 测试覆盖三页 query 与 id；v0.223 在真实无头浏览器 + Echo 服务中以 pageSize=1 实际跨页，验证 CORS 暴露的 cursor 响应头、SDK 迭代与完整列表一致。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 iframe 结束后调用：
  - `iterateSessions({pageSize:1})`，断言至少 2 条（初始 SDK session + chat session），id 顺序/数量等于 `listSessions({limit:50})`；
  - `iterateRuns(session.sessionId,{pageSize:1})`，断言至少 2 条（初始 SDK run + iframe 复用 session 的 run），id 顺序/数量等于 `listRuns(session.sessionId,{limit:50})`；
  - `iterateOwnedRuns({pageSize:1})`，断言至少 2 条，id 顺序/数量等于 `listOwnedRuns({limit:50})`。
  - 报告新增 `sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。
- 无生产/API/DB 改动；仍通过公开 API、临时服务/SQLite/loopback/CORS/profile finally 清理。

## 验证

- 0.222 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0223-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_f12b623738dd48c2b9698e45b21d479e`、`chatRun=run_a4dfb8fa2bdd4e9991d3b4b4b9f1660f`、`iframeRun=run_0b747c262b0e49a79a8a69d1b7edc6b2`、`lastSequence=7`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。`target/browser-acceptance-v0223.log` 仅脚本末 30 行片段。
- 无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；Node/tsc 沿用 v0.222 **25/25**、tsc 0；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
