# ADR 0195：run 列表 createdBefore 严格上界

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0171](0171-run-list-created-after.md)、[ADR 0080](0080-run-list-keyset-cursor.md)

## 背景

`GET /v1/sessions/{sessionId}/runs` 已有 `createdAfter` 严格下界；v0.195 增加对称的 `createdBefore` 严格上界，支持时间窗口查询，仍可与 status/cursor/limit 组合。

## 决策

- `RunStore.listBySession` 新增七参默认重载（在 origin 六参之后加 `Instant createdBefore`）；旧六参/五参兼容路径委托 null。`InMemoryRunStore` / `JdbcRunStore` 覆盖七参：`createdBefore` 非空时只保留 `createdAt.isBefore(createdBefore)` / SQL `created_at < ?`（与 createdAfter 的 `>` 同理）；继续保留 status/createdAfter/keyset/limit 与 ownership 前置校验。JDBC 参数化绑定，无 schema/迁移。
- `RunService.listRuns` 新增七参重载（createdAfter 后加 createdBefore），旧六参委托 null；先 `sessions.requireOwned`、limit/cursor/status 校验不变，再透传；不改变游标/分页顺序。
- `RunController.list` 新增可选 `createdBefore`，`parseInstant(value, field)` 对 createdAfter/createdBefore 同样校验带偏移 ISO-8601，否则 400 并指出字段。
- SDK `listRuns(sessionId,{limit,cursor,status,createdAfter,createdBefore})` 仅非 undefined/null 时依次附加 query；`.d.mts` 加 `createdBefore?: string`。
- 测试：`RunServiceTest` 断言 succeeded + `createdBefore=base+2s` 仅 run_b；`PlatformApiTest` 对 invalid createdBefore 断言 400；SDK query 含 `createdAfter` 后 `createdBefore` 且 URL 编码一致。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0195.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0195-*.log`）。
- 真实 PostgreSQL 16 实库验收（Docker/WSL 已恢复）：`verify-postgres.ps1 -HostPort 55510` 全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，一次性容器已清理，日志 `target/postgres-acceptance-v0195.log`。
