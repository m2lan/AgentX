# ADR 0202：跨 session 当前主体 run 列表

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0080](0080-run-list-keyset-cursor.md)、[ADR 0156](0156-run-list-created-after.md)、[ADR 0195](0195-run-list-created-before.md)

## 背景

主体已经有按 session 的 run 列表（v0.80）及 status/createdAfter/createdBefore 过滤；宿主想在不先列出/选择 session 的情况下查看当前主体的近期 run。v0.202 新增 `GET /v1/runs`，只按当前 embed token 的四字段主体作用域。

## 决策

- `RunStore.listOwned(tenantId,workspaceId,externalUserId,agentId,beforeCreatedAt,beforeRunId,limit,status,createdAfter,createdBefore)` 新方法（默认抛不支持）：`InMemoryRunStore` 精确过滤四字段，`JdbcRunStore` 参数化 SQL `WHERE tenant_id=? AND workspace_id=? AND external_user_id=? AND agent_id=?`，随后 status/createdAfter/createdBefore/keyset/limit；排序仍 `(createdAt DESC, runId DESC)`，无 schema/迁移。
- `RunService.listOwnedRuns` 重载（4/5/6 参）复用 `RunCursor`、limit 1–200（默认 50）、status 校验与 createdAfter/createdBefore 严格窗口，四字段只取自认证 `Principal`；found=limit+1 决定 next cursor，不要求 sessionId、不调用 session ownership、不改变单 session 路径。
- `RunController` 新增 `@GetMapping("/runs")`（与 `/v1/runs/{runId}` 字面路径不冲突），接受 `limit,cursor,status,createdAfter,createdBefore`，非法 instant 400 并指出字段；响应体 RunView[]，分页头复用 `X-AgentX-Run-Next-Cursor`（CORS 已暴露）。
- `AgentXEmbedClient.listOwnedRuns({limit,cursor,status,createdAfter,createdBefore}={})` 调公开 `/v1/runs`，按 listRuns 顺序附加非 null query，返回 `{items,nextCursor}`；`.d.mts` 同步。这不是 admin 全局 run 管理、不返回 input/prompt/参数/结果。
- 测试：`RunServiceTest` 同主体跨 session keyset 三页、status+时间窗口、Bob run 排除、非法 limit/cursor；`JdbcRunStoreListBySessionTest` H2 实时跨 session keyset/状态窗口/Bob 隔离；`PlatformApiTest` 成功返回 runId 与非法 createdBefore 400；SDK query 断言 `/v1/runs`、Authorization、完整参数顺序和 nextCursor null。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0202.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0202-*.log`）。
- 真实 PostgreSQL 16 实库（Docker/WSL 可用）：`verify-postgres.ps1 -HostPort 55512` 全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，一次性容器清理，日志 `target/postgres-acceptance-v0202.log`。
