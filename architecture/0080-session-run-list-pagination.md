# ADR 0080：会话运行列表分页

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0073](0073-session-list-pagination.md)、[ADR 0048](0048-embed-browser-sdk.md)

## 背景

宿主可用 v0.73/0.74 列出和续接会话，但无法看到会话内已经有哪些 run 及其状态。v0.80 添加只读运行列表，便于历史展示/选择；认证与资源归属仍复用既有 session/run 检查。

## 决策

- core `RunCursor`（URL-safe base64 的 `createdAt epochMillis\nrunId`，校验唯一换行/id 非空≤160）与 `RunPage`；`RunStore.listBySession(sessionId, beforeCreatedAt, beforeRunId, limit)` 由 InMemory/JDBC 都实现 `(createdAt DESC, runId DESC)` keyset；JDBC SQL 含 `session_id` 与 keyset/LIMIT，无 offset。
- `RunService.listRuns(principal, sessionId, requestedLimit, cursor)` 先 `sessions.requireOwned` 校验该 session 的精确 tenant/workspace/agent/externalUserId；limit 默认 50、范围 1..200，非法 cursor/limit 400，取 limit+1 判断 hasMore。
- `GET /v1/sessions/{sessionId}/runs` 返回既有 `RunView[]`，只有下一页才返回 `X-AgentX-Run-Next-Cursor`；CORS exposed 加该头（不使用 `*`）。不返回 input/prompt/工具参数/结果/审批 detail，cursor 不是授权凭证；无 schema/迁移/事件。

## 验证

- `RunServiceTest.listRunsUsesOwnedSessionAndKeysetPagination`：两页 `(run_c,run_b)/(run_a)`、只含本 session、BOB 404、非法 limit/cursor。
- `JdbcRunStoreListBySessionTest`：H2 DESC/keyset/session 隔离；`CorsApiTest` 暴露 `X-AgentX-Run-Next-Cursor`。
- 默认 `mvn test`：**306 run / 302 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **306/306**（`-HostPort 55465`，容器已清理）。
