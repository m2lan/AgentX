# ADR 0207：审批投票历史 cursor 分页

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0190](0190-approval-votes-limit.md)、[ADR 0064](0064-approval-votes-query.md)

## 背景

v0.190 的 votes `limit` 截前 N 票但没有续页位置，无法区分恰好 N 条与还有更多。v0.207 在既有 `(decidedAt, approverExternalUserId)` 升序上增加 keyset `cursor` 与明确响应头。

## 决策

- 新增 core `ApprovalVoteCursor(Instant decidedAt, String approverExternalUserId)`（v1 URL-safe base64；approver id 用内部 base64 段避免冒号歧义；空/非法 decode 抛 IllegalArgumentException）与 `ApprovalVotePage(List<ApprovalVote> items, String nextCursor)` record。
- `ToolApprovalService.votesPage(Principal,runId,approvalId,limit,cursor)`：先 `requireViewableRun`（owner 或同 tenant/workspace/agent approver），再按 approvalId 查找且 runId 必须匹配（否则 404）；limit 仍 1–200 否则 400；cursor 长度上限复用 `MAX_CURSOR_LENGTH`，非法 400 `invalid_request`；在 `approvals.votes` 既有升序上过滤严格位于 `(decidedAt, approverExternalUserId)` 之后的票；`limit` 截断时 nextCursor 为最后一条位置，否则 null（未带 limit 不产生 next）。旧 `votes(...limit)` 委托 votesPage(...null).items()。
- `ApprovalController.votes` 返回 `ResponseEntity<List<ApprovalVoteView>>`，新增 `cursor`，截断时设置新常量 `X-AgentX-Approval-Vote-Next-Cursor`；响应体不变，无截断/未带 limit 不设置。该头加入 CORS exposedHeaders（不使用 `*`），不是授权凭证，每次仍重新执行可见性/归属检查。无 schema/迁移/新事件。
- SDK `listApprovalVotesPage(runId,approvalId,{limit?,cursor?})` 用 `requestWithMeta` 返回 `{items,nextCursor}`；`listApprovalVotes` 仍返回数组但可选透传 cursor；`.d.mts`/README 同步。
- 测试：JDBC `ToolApprovalServiceTest` 对两票用 votesPage limit=1 第一页 alice + nextCursor、第二页 bob 且 nextCursor null、非法 cursor 400；SDK mock 断言 votes page query `?limit=1&cursor=vote_cur`、header → nextCursor `vote_next`，旧 listApprovalVotes(limit=1) 仍返回数组。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0207.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0207-*.log`）。
- 真实 PostgreSQL 16 实库：`verify-postgres.ps1 -HostPort 55515` 全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，临时容器清理，日志 `target/postgres-acceptance-v0207.log`。
