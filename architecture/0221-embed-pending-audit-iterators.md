# ADR 0221：嵌入 SDK 待审批队列与审计列表自动翻页迭代器

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0220](0220-embed-session-run-iterators.md)、[ADR 0166](../architecture/0166-pending-approval-filter-cursor.md)

## 背景

SDK 的 `listPendingApprovals` 与 `listAuditToolCalls` 已返回 `{items,nextCursor}`；v0.221 增加 async generator 便利封装，保持既有 approver/auditor 授权、token scope、过滤与 cursor 语义。

## 决策

- `iteratePendingApprovals({toolName,externalUserId,cursor,pageSize=50})`：循环 `listPendingApprovals({...filters,limit:pageSize,cursor:next})`，逐条 yield；`nextCursor===null` return；已有 cursor 且 `nextCursor===cursor` 抛 `Approval pagination cursor did not advance`。
- `iterateAuditToolCalls({runId,externalUserId,toolName,eventType,from,to,cursor,pageSize=100})`：循环 `listAuditToolCalls({...filters,limit:pageSize,cursor:next})`，逐条 yield；未前进抛 `Audit pagination cursor did not advance`。
- 不自动重试/不缓存 token/不绕过服务端角色、scope、过滤、cursor 校验；`.d.mts` 声明 `AsyncGenerator<ToolApprovalView,...>` 与 `AsyncGenerator<ToolCallAuditView,...>`，embed-sdk README 同步；无服务端/API/schema 改动。
- 扩展现有 Node mock（SDK 仍 11，Node 总 24）：
  - pending approvals pageSize=2：首屏 apr_2/apr_3 + pending_next_2，二屏 apr_4 无头；断言 id 与 query `?limit=2&toolName=create_refund&externalUserId=alice`、`...&cursor=pending_next_2`。
  - audit tool calls pageSize=2：首屏 call_1/call_2 + audit_next_2，二屏 call_3 无头；断言 id 与 query `?limit=2&runId=run_1&eventType=tool.call.started`、`...&cursor=audit_next_2` 及 Auth。

## 验证

- Node **24/24**、tsc strict NodeNext exit 0；日志 `target/node-v0221-*.log`。
- 无 Java 改动：默认 Maven 沿用 v0.214 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
