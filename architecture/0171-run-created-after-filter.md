# ADR 0171：会话运行列表 createdAfter 过滤

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0148](0148-run-status-filter.md)、[ADR 0169](0169-session-updated-after-filter.md)

## 背景

宿主增量同步某会话新运行时需要只拉取指定时刻后创建的 run。v0.171 在既有 status 过滤与 keyset 分页上增加可选严格时间下界 `createdAfter`。

## 决策

- `RunStore` 新增默认六参 `listBySession(sessionId, beforeCreatedAt, beforeRunId, limit, RunStatus status, Instant createdAfter)`，createdAfter null 委托旧五参，非 null 默认不支持。`InMemoryRunStore` 与 `JdbcRunStore` 覆盖：在 status 之后、keyset/LIMIT 之前按 `createdAt > createdAfter`（严格）过滤；JDBC SQL `AND created_at > ?`（`JdbcValues.timestamp`）；仍先由 `RunService` 做 session 四字段 owner 校验。
- `RunService.listRuns(principal, sessionId, limit, cursor, status, Instant createdAfter)` 新重载，旧重载委托 null；`RunController` 新增可选 `createdAfter`，先认证后用 `OffsetDateTime.parse(value).toInstant()` 解析带偏移 ISO-8601 instant，非法 400 `invalid_request`。可与 status/cursor 组合 AND，keyset 在过滤序列续页；无新字段/schema/迁移/事件。
- SDK `listRuns(sessionId,{limit,cursor,status,createdAfter})` 仅非 undefined/null 时附加 `createdAfter` query（顺序最后），`.d.mts` 加 `createdAfter?: string`。
- 测试扩展：`RunServiceTest` 验证 status+after 与严格边界；`JdbcRunStoreListBySessionTest` 验证 H2 SQL 同组合；`PlatformApiTest` 验证畸形 createdAfter 400；SDK listRuns 测试断言 query encoding。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0171.log`。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55503`，一次性容器已清理，日志 `target/postgres-acceptance-v0171.log`。
