# ADR 0169：会话列表 updatedAfter 过滤

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0157](0157-session-title-filter.md)、[ADR 0167](0167-approval-list-tool-name-filter.md)

## 背景

宿主按会话更新时间增量同步任务时需要只拉取指定时刻之后更新的会话。v0.169 在既有 title 过滤与 keyset 分页上增加可选严格时间下界 `updatedAfter`。

## 决策

- `SessionRepository` 新增默认九参 `listOwned(..., limit, titleContains, Instant updatedAfter)`，updatedAfter null 委托旧八参，非 null 默认实现抛不支持。`InMemorySessionRepository` 与 `JdbcSessionRepository` 覆盖：在 title 之后、keyset/LIMIT 之前按 `updatedAt > updatedAfter`（严格）过滤；JDBC SQL `AND updated_at > ?`，参数走 `JdbcValues.timestamp`；仍先按四字段 owner 精确 scope。
- `SessionService.list(Principal,Integer,String,String,Instant)` 接收已解析 Instant，旧四参/三参委托；`SessionController` 新增可选 `updatedAfter`，用 `OffsetDateTime.parse(value).toInstant()` 解析带时区偏移 ISO-8601 instant，非法 400 `invalid_request`；先认证再解析。可与 title/cursor 组合 AND，keyset 在过滤序列上续页；无新字段/schema/迁移/事件。
- SDK `listSessions({limit,cursor,title,updatedAfter})` 仅非 undefined/null 时附加 `updatedAfter` query（顺序最后），`.d.mts` 加 `updatedAfter?: string`。
- 测试扩展：`SessionServiceTest` 验证严格 after+title 组合；`JdbcSessionRepositoryListTest` 验证 H2 SQL title+after；`PlatformApiTest` 验证畸形 updatedAfter 400；SDK listSessions 测试断言 query encoding。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0169.log`。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55502`，一次性容器已清理，日志 `target/postgres-acceptance-v0169.log`。
