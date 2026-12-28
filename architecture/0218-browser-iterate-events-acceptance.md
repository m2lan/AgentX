# ADR 0218：真实浏览器 iterateEvents 自动翻页验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0217](0217-embed-iterate-events.md)、[ADR 0205](0205-browser-events-page-cursor.md)

## 背景

v0.217 新增 SDK `iterateEvents` async generator 并以 mock 验证两页；v0.218 在真实无头浏览器 + Echo 服务中跨页读取全部 run events，验证 HTTP `X-AgentX-Run-Event-Next-After` 与逐条 yield 的实际行为。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在既有 `listEventsPage` 断言后，使用：
  ```js
  for await (const event of client.iterateEvents(started.runId, { pageSize: 2 })) { ... }
  ```
  收集全部事件并断言长度、sequence、type 逐项与完整 `listEvents` 结果一致；报告新增 `eventsAutoPaginated=true`。无生产/API/DB 改动，临时服务/SQLite/loopback/CORS/profile finally 清理。

## 验证

- 0.217 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0218-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_0d718247fa7b4d279d65969d26dee72e`、`chatRun=run_1e3000de7aa7431db290764c2a9d00c7`、`iframeRun=run_9a0e1b33e0ff40159fb6869137cbbef1`、`lastSequence=7`、`eventsPageCursor=true`、`eventsAutoPaginated=true`。`target/browser-acceptance-v0218.log` 仅脚本末 30 行片段。
- 无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；Node/tsc 沿用 v0.217 **23/23**、tsc 0；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
