# ADR 0090：MCP 刷新状态只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0087](0087-mcp-explicit-refresh.md)、[ADR 0088](0088-mcp-scheduled-refresh.md)

## 背景

手动和定时 MCP 刷新已有计数/失败日志，但管理员无法通过公共 API 看到当前快照对应的刷新状态。v0.90 添加只读状态查询，不触发刷新、不返回 server/tool 名或上游错误。

## 决策

- `McpConnector` 新增 volatile `McpRefreshStatus`（counts 描述当前 published snapshot；`lastAttemptAt/lastSuccessAt/lastFailureAt` 为 Instant，`lastError` 为最近失败尝试异常类名）。构造时以成功启动发现初始化；`refreshTools()` 成功时更新 counts 与 lastAttempt/Success 并清空 lastError，失败时保留旧 counts 与 lastSuccessAt但记录 attempt/failure/类名后重抛。无持久化/事件/迁移。
- 新 admin-key-only `GET /v1/admin/connectors/mcp/status`（不开放 CORS）：无/错 key 401，无 connector 404；成功返回 `McpRefreshStatusView{servers,readOnlyTools,writeTools,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError}`。只读、不调用 refresh/tools、不返回配置或名称；不改变 v0.87 刷新和 v0.88 调度规则。

## 验证

- `McpConnectorTest.explicitRefreshReplacesSnapshotAndFailureKeepsLastGoodTools` 增加初始/成功/失败状态断言：成功清空 lastError，失败保旧 counts、更新 lastFailureAt 且 lastError 为 `IllegalArgumentException`。
- `McpConnectorAdminControllerTest` 增加 status 方法无/错 key 401、无 connector 404。
- 默认 **309 run / 305 pass / 4 skipped**；Docker PostgreSQL 16 **309/309**（`-HostPort 55468`，容器已清理）。
