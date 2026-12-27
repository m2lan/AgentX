# ADR 0145：admin 全局审计时间线 hour/day 桶

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0122](0122-admin-audit-summary.md)、[ADR 0132](0132-admin-audit-list.md)

## 背景

v0.122 的 admin 全局审计聚合只有整个窗口一个总数，无法直接观察事件随时间的变化。v0.145 在受限窗口内返回按 UTC 对齐小时/天聚合的序列，仍只暴露计数与工具名。

## 决策

- 新 `GET /v1/admin/audit/tool-calls/timeline`（admin key/无 CORS/401），查询参数 `bucket=hour|day`（缺省 hour，其他 400）与 summary 相同的 `runId`/`externalUserId`/`toolName`/`eventType` 可选过滤，`from`/`to` 必填且 `[from,to)` 最长 31 天。
- `ToolCallAuditService.timelineAll` 复用 `validateSummaryFilter`/`requireSummaryWindow`，通过 `AuditStore.findToolCallsAll` 以 500 行 keyset 分页扫描匹配事件，用 `ToolCallAuditSummaryAccumulator` 按 `floor(epochMillis/bucketMillis)` 的 UTC 桶聚合；返回只含非空桶且按 bucketStart 升序的 `ToolCallAuditTimeline`/`ToolCallAuditBucket`。
- 新 protocol view `ToolCallAuditTimelineView{from,to,bucket,buckets}` 与 `ToolCallAuditBucketView{bucketStart,summary:ToolCallAuditSummaryView}`；`ApiViews.toolCallAuditTimeline` 映射。无表/迁移/事件，不返回事件行/参数/结果/错误/模型文本，不改变 scoped auditor 接口或 summary/list/export。`controller.timeline` 默认 hour；`AdminAuditSummaryControllerTest` 扩展现有 3 行 stub 验证单小时桶 total/started/completed/failed 与非法 bucket 400。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0145.log`。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55494`，一次性容器已清理，日志 `target/postgres-acceptance-v0145.log`。Node 仍 **23** 测试；无 schema/迁移变更。
