# ADR 0232：其余 SDK 列表与迭代器 AbortSignal

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0231](0231-event-list-abort-signal.md)、[ADR 0224](0224-embed-cursor-cycle-protection.md)

## 背景

v0.231 只为事件 list/page/iterate 补了 `signal`；其他列表与 opaque cursor 迭代器仍不能取消在途 GET 或在预取消后跳过请求。v0.232 统一剩余读列表 API 的取消语义。

## 决策

- 列表/page 方法接受 `signal` 并透传给 `request`/`requestWithMeta`→fetch：
  - `listSessions`、`listRuns`、`listOwnedRuns`
  - `listApprovals`、`listApprovalsPage`、`listApprovalVotes`、`listApprovalVotesPage`
  - `listAuditToolCalls`、`listPendingApprovals`
- 对应 7 个 opaque cursor 迭代器（iterateSessions/Runs/OwnedRuns/Approvals/ApprovalVotes/AuditToolCalls/PendingApprovals）接受 `signal`，传给 list 调用，并作为第 4 参数传给共享 `iterateCursorPages`；helper 每轮 `loadPage` 前调用 `signal?.throwIfAborted()`。其他过滤/pageSize/cursor 行为不变，事件迭代器采用独立数值校验与同一标准 AbortSignal 语义。
- `.d.mts` 在以上 list/page/iterator options 声明的补 `signal?: AbortSignal`；README 同步。未给非列表单对象方法、OAuth/配额/汇总/导出/交付方法新增 signal。
- Node 事件用例扩展（总 25 不变）：预中止 `iterateApprovals` 不发 fetch 并以 AbortError 拒绝；自定义 fetch 记录 `listSessions` 的 `init.signal`，等于传入 controller.signal，abort 后在途请求以 AbortError 拒绝且只发 1 次。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0232-*.log`。
- 0.225 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0232-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_a7152022447f4097bf214bcf0a9cce7d`、`chatRun=run_d79b88c301d546ffbf4959d4bf750836`、`iframeRun=run_a81910e953584f8cb1435832f56f5251`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
