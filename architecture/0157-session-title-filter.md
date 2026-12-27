# ADR 0157：会话列表 title 子串过滤

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0073](0073-session-list-pagination.md)、[ADR 0074](0074-embed-sdk-session-list.md)

## 背景

`GET /v1/sessions` 只支持 limit/cursor；宿主查找历史会话需拉全量。v0.157 在精确四字段 owner scope 内、keyset 分页前增加可选标题字面子串过滤，不新增授权或数据视图。

## 决策

- `SessionRepository` 增加默认 `listOwned(..., int limit, String titleContains)` 重载：null 委托原方法，否则默认 UnsupportedOperationException；`InMemorySessionRepository` 用 `title.toLowerCase(Locale.ROOT).contains(titleContains)`，`JdbcSessionRepository` 以参数化 `AND LOWER(title) LIKE ? ESCAPE '!'` 实现，并把 `!`,`%`,`_` 分别转义为 `!!`,`!%`,`!_`；过滤在 before keyset/LIMIT 之前。旧七参方法保留并委托 null。
- `SessionService.list(..., String requestedTitle)` 保留旧三参重载：title 可 null；非 null 时 strip 后 1..100 字符，否则 400 `invalid_request`，再降为 Locale.ROOT 小写传给 store；四字段 owner scope 不变，cursor 只在过滤后的序列内续页。`SessionController` 接可选 `title`；SDK `listSessions({limit?,cursor?,title?})` 仅在 title 非 undefined/null 时加到 query，`.d.mts` 同步 `title?: string`。
- 测试扩展 `SessionServiceTest`/`JdbcSessionRepositoryListTest`（ASCII 大小写不敏感、strip、过滤序列 cursor、`%` 按字面），SDK listSessions 测试验证 query 顺序与 URL 编码。无新表/迁移/事件；title 是用户自有会话标题，不扩大 scope；非 ASCII 大小写语义依赖 DB LOWER 实现。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0157.log`。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55498`，一次性容器已清理，日志 `target/postgres-acceptance-v0157.log`。
