# ADR 0086：嵌入 SDK 审计查询辅助

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0020](0020-audit-query-pagination.md)、[ADR 0028](0028-audit-summary.md)、[ADR 0048](0048-embed-browser-sdk.md)

## 背景

服务端 v0.20/v0.28 提供审计工具调用列表、游标分页与汇总，但 SDK 没有对应查询 helper。v0.86 添加两个只读方法，便于宿主使用带 `auditor` 角色和 scope 的 embed token 展示审计元数据/计数。

## 决策

- `AgentXEmbedClient.listAuditToolCalls(options = {})` 只调 `GET /v1/audit/tool-calls`；仅当参数非 undefined/null 时追加 `limit/runId/externalUserId/toolName/eventType/from/to/cursor` query；`requestWithMeta` 返回 `{items, nextCursor}`，`nextCursor` 取 `X-AgentX-Audit-Next-Cursor`（缺失 null）。
- `summarizeAuditToolCalls(options = {})` 只调 `GET /v1/audit/tool-calls/summary`（可选 `runId/externalUserId/toolName/eventType/from/to`），返回既有 `ToolCallAuditSummaryView` 聚合计数；不客户端校验/截断窗口。
- `.d.ts` 导出 `ToolCallAuditView`、`ToolCallAuditToolSummaryView`、`ToolCallAuditSummaryView` 及方法；服务端继续要求 auditor 角色与 token scope，只返回 7 个元数据字段/计数，不返回参数/结果/模型文本；无服务端/表/迁移/事件变化，不消费审批或配额。

## 验证

- `agentx-embed.test.mjs` 新用例：所有过滤参数与 `?` 编码、GET `/v1/audit/tool-calls`、`nextCursor` 从 response header 解包、Bearer；summary 的 `runId/from/to` query 与返回计数/tool 分组。
- Node 总 17（SDK10/chat5/iframe2）全过；Maven 未改：**306 run / 302 pass / 4 skipped**；PostgreSQL 16 **306/306**。
