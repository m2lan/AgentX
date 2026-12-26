# ADR 0132：admin 全局工具调用审计列表

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0020](0020-tool-call-audit-api.md)、[ADR 0022](0022-audit-query-filters-and-cursor.md)、[ADR 0122](0122-admin-audit-summary.md)

## 背景

v0.122 增加了 admin 全局审计聚合，但实际排障仍需逐条查看工具生命周期元数据而不只计数；原有 `/v1/audit/tool-calls` 只允许 auditor embed token 且限于 token 作用域。v0.132 提供独立的 admin-key 全局列表。

## 决策

- `AuditStore` 增加默认 `findToolCallsAll(filter,after,limit)`（默认抛 UnsupportedOperationException，避免未经支持的自定义存储被静默全局扫描）；`JdbcAuditStore` 覆盖为无 tenant/workspace/agent 条件的查询，并把现有 scoped/new global 查询共用的 keyset 排序、过滤、toolName 后置筛选抽成 `readPage`。排序保持 `occurred_at DESC, sequence DESC, run_id DESC`。
- `ToolCallAuditService.pageAll(ToolCallAuditQuery)` 不依赖 Principal，复用过滤/limit/cursor 校验与 `DEFAULT_LIMIT=100`、`MAX_LIMIT=500`；返回 `ToolCallAuditPage`，下一页 cursor 只放既有 `X-AgentX-Audit-Next-Cursor`。
- 新 `GET /v1/admin/audit/tool-calls`（`AdminAuditSummaryController`）仅 admin key、无 CORS、401；返回既有 `ToolCallAuditView` 7 字段（runId、externalUserId、toolCallId、toolName、eventType、sequence、occurredAt），绝不返回参数/结果/错误/模型文本/审批细节；保留旧 `auditor` scoped 接口与 v0.122 summary 语义；无新表/迁移/事件。
- 测试：`JdbcPersistenceTest` 增加跨 tenant `findToolCallsAll` 8 行及 limit=3 keyset 后续 5 行断言；`AdminAuditSummaryControllerTest` 覆盖 list 字段、limit+1 探测、Next-Cursor、filter/cursor 参数、limit=0 400。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0132.log`（本版未增加测试方法，扩展既有测试）。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55488`，一次性容器已清理，日志 `target/postgres-acceptance-v0132.log`。Node 仍 **23** 测试；无 schema/迁移变更。
