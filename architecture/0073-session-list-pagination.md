# ADR 0073：会话列表分页

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0005](0005-session-and-run-ownership.md)、[ADR 0020](0020-audit-query-pagination.md)

## 背景

embed 宿主此前只知道 `createSession` 返回的 sessionId，刷新后无法列出当前主体已有会话。v0.73 添加 owner 精确作用域的只读会话列表和 keyset 分页，沿用现有 SessionView。

## 决策

- `SessionRepository.listOwned(tenantId, workspaceId, externalUserId, agentId, beforeUpdatedAt, beforeSessionId, limit)`：JDBC 以四字段等值过滤，`(updated_at < before OR (updated_at = before AND session_id < beforeId))` keyset，`ORDER BY updated_at DESC, session_id DESC LIMIT ?`；InMemory 同样实现。
- `SessionService.list(Principal, Integer limit, String cursor)`：limit 默认 50、1..200；非法返回 400；`SessionCursor` 为 URL-safe base64 的 `epochMillis\nsessionId`，只接受一个换行、sessionId 非空≤160，否则 400 invalid_request。取 `limit+1` 判断 hasMore，nextCursor 编码最后一页项；游标不参与授权。
- `GET /v1/sessions?limit=&cursor=` 需 bearer Principal，只从 token 四字段过滤；响应体 `SessionView[]`（沿用既有），有下一页才在 `X-AgentX-Session-Next-Cursor` 返回，CORS exposed 增加该头（不使用 `*`）。不能返回其他租户/workspace/agent/user 会话；没有新增表/迁移/事件。

## 验证

- `SessionServiceTest.listUsesOwnerScopeAndKeysetPagination`：limit=2 两页 keyset、owner scope 排除 bob/其他 agent、非法 limit/cursor。
- `JdbcSessionRepositoryListTest`：H2 的 DESC/keyset/ownership 过滤。
- `CorsApiTest` 扩展断言暴露 `X-AgentX-Session-Next-Cursor`。
- 默认 `mvn test`：**304 run / 300 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **304/304**（`-HostPort 55461`，容器已清理）。
