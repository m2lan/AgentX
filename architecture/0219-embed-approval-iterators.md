# ADR 0219：嵌入 SDK 审批与审批投票自动翻页迭代器

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0206](0206-run-approvals-cursor.md)、[ADR 0207](0207-approval-votes-cursor.md)、[ADR 0217](0217-embed-iterate-events.md)

## 背景

v0.206/017 已为 run approvals 和 votes 提供 cursor 页面，host 需自行循环；v0.219 为两者增加 async generator 便利封装，保持公开 HTTP 路径、scope 与参数保密不变。

## 决策

- `iterateApprovals(runId,{status,toolName,cursor,pageSize=100}={})`：
  - 循环 `listApprovalsPage(runId,{status,toolName,limit:pageSize,cursor:next})`，逐条 yield；
  - `nextCursor===null` return；若已有 cursor 且 `nextCursor===cursor`，抛 `Approval pagination cursor did not advance`。
- `iterateApprovalVotes(runId,approvalId,{cursor,pageSize=100}={})`：
  - 循环 `listApprovalVotesPage(runId,approvalId,{limit:pageSize,cursor:next})`，逐条 yield；
  - `nextCursor===null` return；未前进抛 `Approval vote pagination cursor did not advance`。
- 不自动重试、不缓存 token、不绕过服务端 1..200/参数/scope/归属/参数保密；`.d.mts` 声明 `AsyncGenerator<ToolApprovalView,...>` 与 `AsyncGenerator<ApprovalVoteView,...>`，embed-sdk README 同步；无服务端/API/schema 改动。
- Node 扩展现有 approvals mock 用例（SDK 仍 10，Node 总 23）：
  - 审批 pageSize=2：第一页 apr_1/apr_2 + `X-AgentX-Approval-Next-Cursor: cur_run_2`，after cursor 第二页 apr_3 无头；断言 iterateApprovals 三条 id 及两次请求 query（`?status=pending&limit=2`、`?status=pending&limit=2&cursor=cur_run_2`）。
  - 投票 pageSize=2：第一页 approver-1/2 + `X-AgentX-Approval-Vote-Next-Cursor: vote_next_2`，第二页 approver-3 无头；断言 iterateApprovalVotes 三个 id 与 query（`?limit=2`、`?limit=2&cursor=vote_next_2`）。

## 验证

- Node **23/23**、tsc strict NodeNext exit 0；日志 `target/node-v0219-*.log`。
- 无 Java 改动：默认 Maven 沿用 v0.214 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
