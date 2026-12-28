# ADR 0224：SDK 不透明 cursor 多页循环保护

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0222](0222-embed-iterator-guard-tests.md)

## 背景

v0.222 的测试只证明“服务端返回与当前 cursor 相同的值”会被拒绝。对于 7 个使用不透明字符串 cursor 的迭代器（approvals/votes/sessions/runs/ownedRuns/pending/audit），只比较“nextCursor === 当前 cursor”不能发现更长的循环（例如初始 `cycle-a` → `cycle-b` → `cycle-a`）；一旦错误服务端形成循环就会无限请求。

## 决策

- 在 `agentx-embed.mjs` 新增共享 `async function* iterateCursorPages(loadPage, cursor, stalledMessage)`：
  - 用 `Set` 记录初始 cursor（若存在）和每一页返回的 `nextCursor`；
  - `nextCursor === null` return；若 `nextCursor` 已在 Set 中，则抛调用方传入的固定 `... pagination cursor did not advance` 错误；否则加入 Set 并继续。
- 7 个 opaque cursor 迭代器（`iterateApprovals`、`iterateApprovalVotes`、`iterateSessions`、`iterateRuns`、`iterateOwnedRuns`、`iteratePendingApprovals`、`iterateAuditToolCalls`）改为通过该 helper 逐页 `yield*`；参数、过滤、pageSize 默认值、错误文案与 d.mts 不变。`iterateEvents` 继续使用数值 `nextAfter <= cursor` 严格递增保护（数值游标有顺序可比）。
- 扩展现有 Node guard 测试：先验证 8 个相同 cursor 各发 1 次后抛错（仍 8 次）；再切换 mock sessions 为 `cycle-a`→`cycle-b`→`cycle-a`，断言 `iterateSessions({cursor:'cycle-a'})` 在第 2 次请求后抛 `Session pagination cursor did not advance`。Node 总测试数仍 25，仅测试/文档，无服务端/API/schema 改动。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0224-*.log`。
- 0.223 JAR 真实浏览器 smoke 复验 exit 0，完整输出 `target/browser-acceptance-v0224-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_3be08c50e95c410aa11e18b7d0b0bccf`、`chatRun=run_76736ce6b75a4fe28d66efa9432893e9`、`iframeRun=run_f5bacdf9ef934617884cf24e8bef194a`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
