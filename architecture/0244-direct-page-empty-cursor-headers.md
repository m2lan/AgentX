# ADR 0244：SDK 直接 page 方法空 cursor 头校验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0242](0242-sdk-empty-opaque-cursor-rejection.md)

## 背景

v0.242 只让迭代 helper 拒绝空字符串 nextCursor；直接使用 `listSessions`/`listRuns`/page 方法或 audit `export`/`deliver` 的 host 仍可能收到 `nextCursor: ''`，若其按 truthy 循环会发空 cursor 请求。空字符串不是合法 cursor 或末页标记（末页是 `null`）。

## 决策

- 新增 `nextCursorFromHeaders(headers,name,stalledMessage)`：头缺失（`null`）返回 `null`；空字符串立即抛对应既有 `Session/Run/Approval/Approval vote/Audit pagination cursor did not advance`；非空返回原字符串。
- 应用于 `listSessions`、`listRuns`、`listOwnedRuns`、`listApprovalsPage`、`listApprovalVotesPage`、`listAuditToolCalls`、`listPendingApprovals`，以及 `exportAuditToolCalls`、`deliverAuditToolCalls` 的 `nextCursor` 字段。迭代器继续由 page 与 `iterateCursorPages` 同规则保护（`pages.nextCursor` 校验保留）。
- Node guard 测试（总 25 不变）在空 sessions 头的 mock 下追加直接 `listSessions({limit:1})` 断言：抛 `Session pagination cursor did not advance`，期间只 1 次请求。无服务端/API/DB 改动。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0244-*.log`。
- 0.235 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0244-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_787cb27d05cd446daaf12da337f0cfb9`、`chatRun=run_65c5c1a192154928bfd0558a8c2acd59`、`iframeRun=run_1578fd58ece74896b3a17b96f59c80e5`。无 Java 改动：默认 Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。
