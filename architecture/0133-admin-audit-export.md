# ADR 0133：admin 全局工具调用审计导出

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0020](0020-tool-call-audit-api.md)、[ADR 0023](0023-audit-metadata-export.md)、[ADR 0132](0132-admin-audit-list.md)

## 背景

v0.132 增加了 admin 全局审计分页列表，但排障/审计交接仍需要一次导出当前过滤条件的所有匹配页。v0.133 增加与既有 scoped 导出相同格式与安全边界的 admin-key 全局导出。

## 决策

- `ToolCallAuditService.exportAll(query,maxRows)` 使用 `validateSummaryFilter` + `decodeCursor` + `readAll`，忽略 `query.limit()`；`maxRows` 默认 1000、范围 1–5000，返回 `ToolCallAuditPage`（最多 maxRows 行，更多时用既有 keyset 游标）。
- `GET /v1/admin/audit/tool-calls/export` 仅 admin key、无 CORS、401；过滤参数同 v0.132 全局列表；`format` 缺省 csv 或 jsonl，复用 `AuditExportFormat` / `AuditExportWriter`；响应附件（Content-Disposition）、`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`；只在有更多时通过 `X-AgentX-Audit-Next-Cursor` 给下一页。只导出 `ToolCallAuditView` 7 个安全字段，不含参数/结果/错误/模型文本/审批细节。
- `AdminAuditSummaryController` 注入 `ObjectMapper` 仅用于 JSONL writer；旧 `auditor` scoped 导出与 v0.132 list/summary 语义不变；不新增表/迁移/事件。`AdminAuditSummaryControllerTest` 覆盖 CSV 内容/附件/no-store/nosniff/Next-Cursor 和 `maxRows=2` 取前 2 行。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0133.log`（本版未增加测试方法，扩展既有测试）。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55489`，一次性容器已清理，日志 `target/postgres-acceptance-v0133.log`。Node 仍 **23** 测试；无 schema/迁移变更。
