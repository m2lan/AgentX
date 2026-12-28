# ADR 0196：session 列表 updatedBefore 严格上界

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0169](0169-session-list-updated-after.md)、[ADR 0073](0073-session-list-keyset-pagination.md)

## 背景

`GET /v1/sessions` 已有 `updatedAfter` 严格下界；v0.196 增加对称的 `updatedBefore` 严格上界，支持与 title/cursor/limit 组合的时间窗口查询。

## 决策

- `SessionRepository.listOwned` 新增十参默认重载（在 updatedAfter 之后加 `Instant updatedBefore`），旧九参/旧重载兼容委托 null。`InMemorySessionRepository` / `JdbcSessionRepository` 覆盖十参：updatedBefore 非空时只保留 `updatedAt.isBefore(updatedBefore)` / 参数化 SQL `updated_at < ?`（与 updatedAfter 的 `>` 同理）；继续保留五字段 scope、title、updatedAfter、keyset、limit。
- `SessionService.list` 新增六参重载（title/updatedAfter 后加 updatedBefore），旧五参委托 null；所有 limit/cursor/title 校验与 ownership 前置过滤不变，不改变游标语义。
- `SessionController.list` 新增可选 `updatedBefore`；`parseInstant(value, field)` 对 updatedAfter/updatedBefore 同样校验带偏移 ISO-8601，否则 400 并指出字段。
- SDK `listSessions({limit,cursor,title,updatedAfter,updatedBefore})` 仅非 undefined/null 时依次附加 query；`.d.mts` 加 `updatedBefore?: string`。
- 测试：`SessionServiceTest` 断言 `updatedBefore=base+1s` 严格排除等时 sess_b 只留 sess_a，`title=report` + `updatedBefore=base+2s` 返回 `sess_b,sess_a`；`PlatformApiTest` invalid `updatedBefore` 400；SDK query 含 created/updatedBefore 编码。无 schema/迁移/新事件。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0196.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0196-*.log`）。
- 真实 PostgreSQL 16 实库（Docker/WSL 已恢复）：`verify-postgres.ps1 -HostPort 55511` 全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，一次性容器清理，日志 `target/postgres-acceptance-v0196.log`。
