# ADR 0206：run approvals 列表 cursor 分页

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0186](0186-run-approvals-limit.md)、[ADR 0022](0022-pending-approvals-filter-cursor.md)

## 背景

`GET /v1/runs/{runId}/approvals` 的 `limit`（v0.186）只能截前 N 条，调用方无法可靠续页且全量 N 条不表示还有后续。v0.206 增加 `cursor` 和高水位响应头，沿用现有授权与过滤。

## 决策

- 新增 core `ToolApprovalPage(List<ToolApproval> items, String nextCursor)` record；`ToolApprovalService.listPage(runId,status,toolName,limit,cursor)` 复用现有 status/toolName/limit 校验、非 RUNNING run 的 PENDING→CANCELLED 归一化与 `approvals.findByRun` 既有 `(created_at, approval_id)` 升序。`cursor` 用 `PendingApprovalCursor.decode`（v1 URL-safe base64 `(createdAt,approvalId)`）并限制长度/非法返回 `400 invalid_request`；过滤后只保留严格位于 cursor 之后的记录。`filtered.size()>limit` 时返回前 limit 条，`nextCursor` 为最后一条的 `(createdAt,approvalId)`；否则 null。无 limit 时可按 cursor 过滤但不产生 nextCursor。旧 `list(...limit)` 委托 `listPage(...null).items()`（同一输出），旧 `list(Principal,...)` 委托 `listPage(Principal,...null).items()`。
- `ToolApprovalService.listPage(Principal,runId,status,toolName,limit,cursor)` 先 `requireViewableRun`（owner 或同 tenant/workspace/agent 的 approver；否则 404）再调用 run 级方法；PENDING 归一化仍在授权后。无 schema/迁移/新事件。
- `ApprovalController` 的 run approvals GET 改为 `ResponseEntity<List<ToolApprovalView>>`，新增可选 `cursor`，截断时用既有 `NEXT_CURSOR_HEADER`=`X-AgentX-Approval-Next-Cursor`（CORS 已暴露；与 pending 队列同头名但各自 endpoint 的 keyset 位置；不是授权凭证，无截断/未带 limit 不返回该头）。
- SDK `listApprovalsPage(runId,{status,toolName,limit,cursor})` 用 `requestWithMeta` 返回 `{items,nextCursor}`；`listApprovals` 仍返回数组但可选透传 `cursor`；`.d.mts`/README 同步。
- 测试：ToolApprovalApiTest 断言 `limit=1` 返回 header、cursor 下一页只返回第二审批且无 header、非法 cursor 400；SDK mock 断言 `listApprovalsPage` query 顺序与 header → `{items,nextCursor:'cur_run'}`，旧 helper 仍工作；JDBC/PG 全量回归。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0206.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0206-*.log`）。
- 真实 PostgreSQL 16 实库：`verify-postgres.ps1 -HostPort 55514` 全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，临时容器清理，日志 `target/postgres-acceptance-v0206.log`。
