# ADR 0122：admin 全局工具调用审计聚合

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0030](0030-tool-call-audit-summary.md)、[ADR 0121](0121-admin-application-info.md)

## 背景

现有 `/v1/audit/tool-calls/summary` 需要 `auditor` embed token 且只聚合 token 作用域；host 运维用 admin key 需要全局工具生命周期计数。v0.122 增加明确独立的管理路由，不放宽现有 auditor 接口。

## 决策

- admin-key-only `GET /v1/admin/audit/tool-calls/summary`（无 CORS、无/错 key 401）跨全部 tenant/workspace/agent 聚合三类工具生命周期事件。`ToolCallAuditService.summaryAll(ToolCallAuditSummaryQuery)` 不依赖 Principal/角色，但复用同一过滤校验；`from`/`to` 必填、`[from,to)` 最长 31 天，可再按 `runId`/`externalUserId`/`toolName`/`eventType` 收窄。返回现有 `ToolCallAuditSummaryView` 计数与排序（`totalEvents DESC, toolName ASC`），不返回事件行/用户标识/参数/结果/错误/模型文本；无新表/迁移/事件、不写库/不调用工具。
- `AuditStore` 增加默认 `summarizeAllToolCalls(filter)`（默认抛 UnsupportedOperationException，避免未经支持的自定义存储被悄悄广域扫描）；`JdbcAuditStore` 覆盖为无 tenant/workspace/agent 条件的只读 GROUP/aggregate 路径，复用相同 `appendFilter`。保留 `summarizeToolCalls(scope...)` 原语义；`ToolCallAuditService.summary(actor,query)` 仍要求 auditor 且只按 token scope。
- 测试：`JdbcPersistenceTest.auditSummaryAggregatesWithinScopeAndHonoursTheSameFilters` 增加跨 tenant 的全局聚合断言；新 `AdminAuditSummaryControllerTest` 覆盖映射、过滤透传、缺时间窗 400、admin key 401。

## 验证

- 默认 `mvn test`：**325 run / 321 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0122.log`。
- Docker PostgreSQL 16 全量：**325/325**，`-HostPort 55484`，一次性容器已清理，日志 `target/postgres-acceptance-v0122.log`。Node 仍 **23** 测试；无 schema/迁移变更。
